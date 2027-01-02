package net.officefloor.cloud.cloudformation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * Puts an application together from the definitions of its components, as the
 * key command does.
 * <p>
 * Every component's definition is loaded into one model. The shared parts,
 * such as the distribution, the web ACL and each application's role, are then
 * worked out together, so a shared limit passed, such as too many WAF rules for
 * the CloudFront plan, fails here, before deploying, naming the components.
 * <p>
 * Writes each stack's CloudFormation and a manifest telling the deployer the
 * order, Regions, inputs, secrets and work after deployment.
 *
 * @author Daniel Sagenschneider
 */
public class ApplicationAssembly {

	/**
	 * Format of the manifest.
	 */
	public static final String MANIFEST_FORMAT = "officecloud.deployment";

	/**
	 * Version of the manifest format written.
	 */
	public static final int MANIFEST_VERSION = 1;

	/**
	 * File name of the manifest.
	 */
	public static final String MANIFEST_FILE = "deployment.json";

	private final List<String> components = new ArrayList<>();

	private final CloudFormationTemplate template = new CloudFormationTemplate();

	/**
	 * Puts the components together.
	 *
	 * @param definitions {@link ComponentDefinition} of each component.
	 * @throws IllegalStateException If the components do not fit together.
	 */
	public ApplicationAssembly(List<ComponentDefinition> definitions) throws IllegalStateException {
		if (definitions.isEmpty()) {
			throw new IllegalStateException("An application needs at least one component");
		}
		for (ComponentDefinition definition : definitions) {
			if (this.components.contains(definition.getComponent())) {
				throw new IllegalStateException("Two components are named " + definition.getComponent());
			}
			this.components.add(definition.getComponent());
			try {
				definition.load(this.template);
			} catch (IllegalStateException ex) {
				throw new IllegalStateException(
						"Component " + definition.getComponent() + " does not fit with " + this.loadedBefore(definition)
								+ ": " + ex.getMessage(),
						ex);
			}
		}

		// Shared parts, worked out together, checking their limits
		this.template.complete();
	}

	private String loadedBefore(ComponentDefinition definition) {
		List<String> before = new ArrayList<>(this.components);
		before.remove(definition.getComponent());
		return before.isEmpty() ? "itself" : String.join(", ", before);
	}

	/**
	 * Obtains the names of the components.
	 *
	 * @return Names, in the order given.
	 */
	public List<String> getComponents() {
		return List.copyOf(this.components);
	}

	/**
	 * Obtains the application's template, with its related stacks.
	 *
	 * @return {@link CloudFormationTemplate}.
	 */
	public CloudFormationTemplate getTemplate() {
		return this.template;
	}

	/**
	 * Writes each stack's CloudFormation and the manifest.
	 *
	 * @param directory Directory, such as
	 *                  <code>target/officecloud/production</code>.
	 * @return Files written.
	 * @throws IOException If fails to write.
	 */
	public List<Path> write(Path directory) throws IOException {
		return write(this.template, this.components, directory);
	}

	/**
	 * Writes each stack's CloudFormation and the manifest of a template, such as
	 * one put together by other means.
	 *
	 * @param template   Application's {@link CloudFormationTemplate}.
	 * @param components Names of the components it is made of.
	 * @param directory  Directory to write to.
	 * @return Files written.
	 * @throws IOException If fails to write.
	 */
	public static List<Path> write(CloudFormationTemplate template, List<String> components, Path directory)
			throws IOException {
		Files.createDirectories(directory);
		List<Path> written = new ArrayList<>();

		// Each stack, in deployment order
		List<Object> stacks = new ArrayList<>();
		for (CloudFormationTemplate stack : template.getDeploymentOrder()) {
			String file = stack.getStackKey() + ".json";
			written.add(writeFile(directory.resolve(file), stack.toJson()));

			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("Stack", stack.getStackKey());
			stack.getRegion().ifPresent((region) -> entry.put("Region", region));
			entry.put("Template", file);
			List<Object> inputs = new ArrayList<>();
			List<String> inputParameters = new ArrayList<>();
			for (CloudFormationTemplate.StackInput input : stack.getInputs()) {
				inputs.add(Map.of("Parameter", input.getParameter(), "Stack", input.getStack(), "Output",
						input.getOutput()));
				inputParameters.add(input.getParameter());
			}
			entry.put("Inputs", inputs);
			List<String> parameters = new ArrayList<>(stack.getParameters().keySet());
			parameters.removeAll(inputParameters);
			entry.put("Parameters", parameters);
			if (!stack.getGeneratedParameters().isEmpty()) {
				// A random secret the deployer makes once, and keeps
				entry.put("GeneratedParameters", List.copyOf(stack.getGeneratedParameters()));
			}
			// Hosting left out when run locally, where it runs by other means
			entry.put("NotRunLocally", stack.getNotRunLocally());
			stacks.add(entry);
		}

		// What the deployer does around the stacks
		Map<String, Object> manifest = new LinkedHashMap<>();
		manifest.put("Format", MANIFEST_FORMAT);
		manifest.put("Version", MANIFEST_VERSION);
		manifest.put("Components", components);
		manifest.put("Stacks", stacks);
		if (template.getSecretsPath() != null) {
			manifest.put("SecretsPath", template.getSecretsPath());
		}
		List<Object> secrets = new ArrayList<>();
		for (CloudFormationTemplate.SecretRequirement secret : template.getSecrets()) {
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("Name", secret.getName());
			entry.put("Source", secret.getSource().name());
			entry.put("Description", secret.getDescription());
			if (secret.getLocal() != null) {
				entry.put("Local", secret.getLocal().name());
			}
			// The first provides it, the rest reuse it
			entry.put("Components", secret.getComponents());
			secrets.add(entry);
		}
		manifest.put("Secrets", secrets);
		List<Object> work = new ArrayList<>();
		for (AfterDeploymentWork item : template.getAfterDeployments().values()) {
			work.add(item.save());
		}
		manifest.put("AfterDeployments", work);
		List<Object> seeds = new ArrayList<>();
		for (Seed seed : template.getSeeds().values()) {
			seeds.add(seed.save());
		}
		manifest.put("Seeds", seeds);
		List<Object> standIns = new ArrayList<>();
		for (LocalStandIn standIn : template.getLocalStandIns().values()) {
			standIns.add(standIn.save());
		}
		manifest.put("LocalStandIns", standIns);
		List<Object> ways = new ArrayList<>();
		for (AdministratorWay way : template.getAdministratorWays().values()) {
			ways.add(way.save());
		}
		manifest.put("AdministratorWays", ways);
		List<Object> lookups = new ArrayList<>();
		for (SessionLookup lookup : template.getSessionLookups().values()) {
			lookups.add(lookup.save());
		}
		manifest.put("SessionLookups", lookups);
		List<Object> signIns = new ArrayList<>();
		for (SignIn signIn : template.getSignIns().values()) {
			signIns.add(signIn.save());
		}
		manifest.put("SignIns", signIns);
		List<Object> uploads = new ArrayList<>();
		for (Upload upload : template.getUploads()) {
			uploads.add(upload.save(true));
		}
		manifest.put("Uploads", uploads);
		List<Object> schedules = new ArrayList<>();
		for (Object part : template.getParts()) {
			if (part instanceof Schedules) {
				for (Schedules.Schedule schedule : ((Schedules) part).getSchedules()) {
					// Called by a timer when run locally, as the rules are not there
					schedules.add(Map.of("Path", schedule.path(), "Minutes", schedule.interval().toMinutes()));
				}
			}
		}
		manifest.put("Schedules", schedules);
		StringBuilder json = new StringBuilder();
		Json.write(manifest, json);
		written.add(writeFile(directory.resolve(MANIFEST_FILE), json.toString()));
		return written;
	}

	/**
	 * Writes a file whole, so a failure never leaves it half written.
	 *
	 * @param file    File.
	 * @param content Content.
	 * @return File.
	 * @throws IOException If fails to write.
	 */
	private static Path writeFile(Path file, String content) throws IOException {
		Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
		Files.writeString(temporary, content, StandardCharsets.UTF_8);
		Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		return file;
	}

}
