package net.officefloor.cloud.cloudformation;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * What one component of an application needs deployed, in OfficeCloud's shared
 * format, so components built with different tools describe themselves the
 * same way: the back end while OfficeFloor compiles, a front end through its
 * build's plugin, and later others.
 * <p>
 * It holds only what the component added, never what completing works out.
 * The key command loads every component's definition into one model, where
 * the shared parts, such as the distribution, the web ACL and each
 * application's role, are worked out together.
 * <p>
 * Never holds a secret's value, only that the secret is needed.
 *
 * @author Daniel Sagenschneider
 */
public class ComponentDefinition {

	/**
	 * Format of a component definition.
	 */
	public static final String FORMAT = "officecloud.component";

	/**
	 * Version of the format written.
	 */
	public static final int VERSION = 1;

	/**
	 * Where a built jar carries its definition.
	 */
	public static final String JAR_ENTRY = "META-INF/officecloud/component.json";

	/**
	 * Where a component's folder holds its built definition: a Java build's
	 * classes, then a front end's built bundle.
	 */
	public static final List<String> FOLDER_LOCATIONS = List.of("target/classes/" + JAR_ENTRY,
			"dist/.officecloud/component.json");

	/**
	 * Loads each part saved by its id.
	 */
	private static final Map<String, BiConsumer<CloudFormationTemplate, Map<String, Object>>> PART_LOADERS = Map.of(
			FrontDoor.PART_ID, FrontDoor::load, WebAcl.PART_ID, WebAcl::load, Workloads.PART_ID, Workloads::load,
			ContentSecurityPolicy.PART_ID, ContentSecurityPolicy::load, Schedules.PART_ID, Schedules::load);

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Writes what a component added to its template, as its definition.
	 *
	 * @param template  {@link CloudFormationTemplate} the component was compiled
	 *                  into, not yet completed.
	 * @param component Name of the component, such as <code>app</code>.
	 * @return Definition, as JSON.
	 * @throws IllegalStateException If the template cannot be saved.
	 */
	public static String write(CloudFormationTemplate template, String component) throws IllegalStateException {
		checkName(component);
		if (template.isCompleted()) {
			throw new IllegalStateException("Write the definition before completing the template, so it holds only what "
					+ component + " added");
		}
		if (!template.getStacks().isEmpty()) {
			throw new IllegalStateException("Related stacks are worked out when the components are put together");
		}

		Map<String, Object> definition = new LinkedHashMap<>();
		definition.put("Format", FORMAT);
		definition.put("Version", VERSION);
		definition.put("Component", component);

		// Resources
		Map<String, Object> resources = new LinkedHashMap<>();
		for (Map.Entry<String, CloudFormationTemplate.Resource> entry : template.getResources().entrySet()) {
			Map<String, Object> resource = new LinkedHashMap<>();
			resource.put("Type", entry.getValue().getType());
			if (!entry.getValue().getDependsOn().isEmpty()) {
				resource.put("DependsOn", entry.getValue().getDependsOn());
			}
			resource.put("Properties", entry.getValue().getProperties());
			if (!entry.getValue().isRunLocally()) {
				resource.put("Local", false);
			}
			if (entry.getValue().isKept()) {
				resource.put("Kept", true);
			}
			resources.put(entry.getKey(), resource);
		}
		definition.put("Resources", resources);

		// Least access the component's code needs
		List<Object> statements = new ArrayList<>();
		for (CloudFormationTemplate.Statement statement : template.getStatements()) {
			statements.add(Map.of("Action", statement.getActions(), "Resource", statement.getResource()));
		}
		definition.put("Statements", statements);

		// Settings, parameters and outputs
		definition.put("Settings", template.getSettings());
		Map<String, Object> parameters = new LinkedHashMap<>();
		for (Map.Entry<String, String> parameter : template.getParameters().entrySet()) {
			String defaultValue = template.getParameterDefaults().get(parameter.getKey());
			if (template.getGeneratedParameters().contains(parameter.getKey())) {
				parameters.put(parameter.getKey(), Map.of("Description", parameter.getValue(), "Generated", true));
				continue;
			}
			parameters.put(parameter.getKey(), (defaultValue == null) ? parameter.getValue()
					: Map.of("Description", parameter.getValue(), "Default", defaultValue));
		}
		definition.put("Parameters", parameters);
		definition.put("Outputs", template.getOutputs());

		// Secrets needed, never their values
		if (template.getSecretsPath() != null) {
			definition.put("SecretsPath", template.getSecretsPath());
		}
		List<Object> secrets = new ArrayList<>();
		for (CloudFormationTemplate.SecretRequirement secret : template.getSecrets()) {
			Map<String, Object> saved = new LinkedHashMap<>();
			saved.put("Name", secret.getName());
			saved.put("Source", secret.getSource().name());
			saved.put("Description", secret.getDescription());
			if (secret.getLocal() != null) {
				saved.put("Local", secret.getLocal().name());
			}
			secrets.add(saved); // the definition's own component, so not named
		}
		definition.put("Secrets", secrets);

		// Shared parts, as plain data
		Map<String, Object> parts = new LinkedHashMap<>();
		for (Object part : template.getParts()) {
			if (!(part instanceof ModelPart)) {
				throw new IllegalStateException(part.getClass().getName() + " cannot be saved, as it is not a "
						+ ModelPart.class.getSimpleName());
			}
			ModelPart modelPart = (ModelPart) part;
			if (!PART_LOADERS.containsKey(modelPart.getPartId())) {
				throw new IllegalStateException("Part " + modelPart.getPartId() + " cannot be loaded again");
			}
			parts.put(modelPart.getPartId(), modelPart.save());
		}
		definition.put("Parts", parts);

		// Completing steps must come from the parts, so are worked out again
		for (String id : template.getCompletionIds()) {
			if (!PART_LOADERS.containsKey(id)) {
				throw new IllegalStateException("Completing step " + id + " cannot be saved. Use a "
						+ ModelPart.class.getSimpleName() + " instead");
			}
		}

		// Work once deployed, as data, run by the deployer
		List<Object> work = new java.util.ArrayList<>();
		for (AfterDeploymentWork item : template.getAfterDeployments().values()) {
			Map<String, Object> saved = item.save();
			saved.remove("Component"); // the definition's own
			work.add(saved);
		}
		definition.put("AfterDeployments", work);

		// Seed data loaded when run locally, as data
		List<Object> seeds = new ArrayList<>();
		for (Seed seed : template.getSeeds().values()) {
			Map<String, Object> saved = seed.save();
			saved.remove("Component"); // the definition's own
			seeds.add(saved);
		}
		definition.put("Seeds", seeds);

		// Stand ins started when run locally, as data
		List<Object> standIns = new ArrayList<>();
		for (LocalStandIn standIn : template.getLocalStandIns().values()) {
			Map<String, Object> saved = standIn.save();
			saved.remove("Component"); // the definition's own
			standIns.add(saved);
		}
		definition.put("LocalStandIns", standIns);

		// Ways an administrator of the live application is made, as data
		List<Object> ways = new ArrayList<>();
		for (AdministratorWay way : template.getAdministratorWays().values()) {
			Map<String, Object> saved = way.save();
			saved.remove("Component"); // the definition's own
			ways.add(saved);
		}
		definition.put("AdministratorWays", ways);

		// Where sessions are looked in when run locally, as data
		List<Object> lookups = new ArrayList<>();
		for (SessionLookup lookup : template.getSessionLookups().values()) {
			Map<String, Object> saved = lookup.save();
			saved.remove("Component"); // the definition's own
			lookups.add(saved);
		}
		definition.put("SessionLookups", lookups);

		// Where a person signs in with a user name and password, as data
		List<Object> signIns = new ArrayList<>();
		for (SignIn signIn : template.getSignIns().values()) {
			Map<String, Object> saved = signIn.save();
			saved.remove("Component"); // the definition's own
			signIns.add(saved);
		}
		definition.put("SignIns", signIns);

		// What the deployer uploads from the component's artifact
		List<Object> uploads = new java.util.ArrayList<>();
		for (Upload upload : template.getUploads()) {
			uploads.add(upload.save(false));
		}
		definition.put("Uploads", uploads);

		StringBuilder json = new StringBuilder();
		Json.write(definition, json);
		return json.toString();
	}

	/**
	 * Reads a definition.
	 *
	 * @param json Definition, as JSON.
	 * @return {@link ComponentDefinition}.
	 * @throws IllegalArgumentException If not a definition this can read.
	 */
	@SuppressWarnings("unchecked")
	public static ComponentDefinition read(String json) throws IllegalArgumentException {
		Map<String, Object> definition;
		try {
			definition = mapper.readValue(json, Map.class);
		} catch (RuntimeException ex) {
			throw new IllegalArgumentException("Component definition is not valid JSON");
		}
		if (!FORMAT.equals(definition.get("Format"))) {
			throw new IllegalArgumentException("Not a component definition: no Format of " + FORMAT);
		}
		Object version = definition.get("Version");
		if (!(version instanceof Number) || (((Number) version).intValue() > VERSION)) {
			throw new IllegalArgumentException(
					"Component definition version " + version + " is newer than this OfficeCloud reads, " + VERSION);
		}
		Object component = definition.get("Component");
		if (!(component instanceof String)) {
			throw new IllegalArgumentException("Component definition has no Component name");
		}
		checkName((String) component);
		return new ComponentDefinition((String) component, definition);
	}

	/**
	 * Finds and reads the definition of a component, from its folder or a built
	 * jar.
	 *
	 * @param location Folder of the component, or its built jar.
	 * @return {@link ComponentDefinition}.
	 * @throws IOException If none is found or it cannot be read.
	 */
	public static ComponentDefinition find(Path location) throws IOException {
		if (!Files.exists(location)) {
			throw new IOException("No component at " + location + ". Build the component first, or check its path");
		}
		if (Files.isDirectory(location)) {
			for (String relative : FOLDER_LOCATIONS) {
				Path file = location.resolve(relative);
				if (Files.isRegularFile(file)) {
					return read(Files.readString(file, StandardCharsets.UTF_8));
				}
			}
			throw new IOException("No component definition in " + location + ". Build the component first. Looked in "
					+ FOLDER_LOCATIONS);
		}
		try (ZipFile jar = new ZipFile(location.toFile())) {
			ZipEntry entry = jar.getEntry(JAR_ENTRY);
			if (entry == null) {
				throw new IOException("No component definition " + JAR_ENTRY + " in " + location);
			}
			try (InputStream input = jar.getInputStream(entry)) {
				return read(new String(input.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
	}

	private static void checkName(String component) {
		if ((component == null) || !component.matches("[a-z][a-z0-9-]{0,39}")) {
			throw new IllegalArgumentException(
					"Component name must be lower case letters, digits and hyphens, starting with a letter: " + component);
		}
	}

	private final String component;

	private final Map<String, Object> definition;

	private ComponentDefinition(String component, Map<String, Object> definition) {
		this.component = component;
		this.definition = definition;
	}

	/**
	 * Obtains the name of the component.
	 *
	 * @return Name.
	 */
	public String getComponent() {
		return this.component;
	}

	/**
	 * Adds the component's definition to an application's template, with each
	 * entry recorded as the component's.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 */
	@SuppressWarnings("unchecked")
	public void load(CloudFormationTemplate template) {
		String previous = template.getComponent();
		template.setComponent(this.component);
		try {
			Map<String, Object> resources = (Map<String, Object>) this.definition.getOrDefault("Resources", Map.of());
			for (Map.Entry<String, Object> entry : resources.entrySet()) {
				Map<String, Object> resource = (Map<String, Object>) entry.getValue();
				CloudFormationTemplate.Resource added = template.addResource(entry.getKey(),
						(String) resource.get("Type"), (Map<String, Object>) resource.getOrDefault("Properties", Map.of()));
				for (Object dependsOn : (List<Object>) resource.getOrDefault("DependsOn", List.of())) {
					added.dependsOn((String) dependsOn);
				}
				if (Boolean.FALSE.equals(resource.get("Local"))) {
					added.notRunLocally();
				}
				if (Boolean.TRUE.equals(resource.get("Kept"))) {
					added.kept();
				}
			}
			for (Object item : (List<Object>) this.definition.getOrDefault("Statements", List.of())) {
				Map<String, Object> statement = (Map<String, Object>) item;
				template.allow((List<String>) statement.get("Action"), statement.get("Resource"));
			}
			for (Map.Entry<String, Object> setting : ((Map<String, Object>) this.definition.getOrDefault("Settings",
					Map.of())).entrySet()) {
				template.setting(setting.getKey(), setting.getValue());
			}
			for (Map.Entry<String, Object> parameter : ((Map<String, Object>) this.definition
					.getOrDefault("Parameters", Map.of())).entrySet()) {
				if (parameter.getValue() instanceof Map) {
					Map<String, Object> described = (Map<String, Object>) parameter.getValue();
					if (Boolean.TRUE.equals(described.get("Generated"))) {
						template.generatedParameter(parameter.getKey(), (String) described.get("Description"));
						continue;
					}
					template.parameter(parameter.getKey(), (String) described.get("Description"),
							(String) described.get("Default"));
				} else {
					template.parameter(parameter.getKey(), (String) parameter.getValue());
				}
			}
			for (Map.Entry<String, Object> output : ((Map<String, Object>) this.definition.getOrDefault("Outputs",
					Map.of())).entrySet()) {
				template.output(output.getKey(), output.getValue());
			}
			Object secretsPath = this.definition.get("SecretsPath");
			if (secretsPath != null) {
				template.secretsPath((String) secretsPath);
			}
			for (Object item : (List<Object>) this.definition.getOrDefault("Secrets", List.of())) {
				Map<String, Object> secret = (Map<String, Object>) item;
				Object local = secret.get("Local");
				template.requireSecret((String) secret.get("Name"),
						CloudFormationTemplate.SecretSource.valueOf((String) secret.get("Source")),
						(String) secret.get("Description"),
						(local instanceof String) ? CloudFormationTemplate.LocalSecret.valueOf((String) local) : null);
			}
			for (Map.Entry<String, Object> part : ((Map<String, Object>) this.definition.getOrDefault("Parts",
					Map.of())).entrySet()) {
				BiConsumer<CloudFormationTemplate, Map<String, Object>> loader = PART_LOADERS.get(part.getKey());
				if (loader == null) {
					throw new IllegalArgumentException(
							"Component " + this.component + " has part " + part.getKey() + ", which this OfficeCloud cannot load");
				}
				loader.accept(template, (Map<String, Object>) part.getValue());
			}
			for (Object saved : (List<Object>) this.definition.getOrDefault("AfterDeployments", List.of())) {
				template.afterDeployment(AfterDeploymentWork.load((Map<String, Object>) saved, this.component));
			}
			for (Object saved : (List<Object>) this.definition.getOrDefault("Seeds", List.of())) {
				template.seed(Seed.load((Map<String, Object>) saved, this.component));
			}
			for (Object saved : (List<Object>) this.definition.getOrDefault("LocalStandIns", List.of())) {
				template.localStandIn(LocalStandIn.load((Map<String, Object>) saved, this.component));
			}
			for (Object saved : (List<Object>) this.definition.getOrDefault("AdministratorWays", List.of())) {
				template.administratorWay(AdministratorWay.load((Map<String, Object>) saved, this.component));
			}
			for (Object saved : (List<Object>) this.definition.getOrDefault("SessionLookups", List.of())) {
				template.sessionLookup(SessionLookup.load((Map<String, Object>) saved, this.component));
			}
			for (Object saved : (List<Object>) this.definition.getOrDefault("SignIns", List.of())) {
				template.signIn(SignIn.load((Map<String, Object>) saved, this.component));
			}
			for (Object saved : (List<Object>) this.definition.getOrDefault("Uploads", List.of())) {
				template.upload(Upload.load((Map<String, Object>) saved, this.component));
			}
		} finally {
			template.setComponent(previous);
		}
	}

}
