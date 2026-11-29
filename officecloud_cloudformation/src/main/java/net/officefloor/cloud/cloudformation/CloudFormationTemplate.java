package net.officefloor.cloud.cloudformation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * <p>
 * CloudFormation template that modules add their infrastructure to while
 * OfficeFloor compiles the application.
 * <p>
 * Adding the same resource twice, such as when two applications use the same
 * table, keeps one when they agree, and fails clearly when they differ.
 *
 * @author Daniel Sagenschneider
 */
public class CloudFormationTemplate {

	/**
	 * Creates a <code>Ref</code> to a resource.
	 *
	 * @param logicalId Logical id of the resource.
	 * @return <code>Ref</code>.
	 */
	public static Map<String, Object> ref(String logicalId) {
		return Map.of("Ref", logicalId);
	}

	/**
	 * Creates a <code>Fn::GetAtt</code> of a resource.
	 *
	 * @param logicalId Logical id of the resource.
	 * @param attribute Attribute, such as <code>Arn</code>.
	 * @return <code>Fn::GetAtt</code>.
	 */
	public static Map<String, Object> getAtt(String logicalId, String attribute) {
		return Map.of("Fn::GetAtt", List.of(logicalId, attribute));
	}

	/**
	 * Creates a <code>Fn::Sub</code>, such as for an ARN built from the stack's
	 * Region and account.
	 *
	 * @param value Value with <code>${...}</code> parts, such as
	 *              <code>arn:${AWS::Partition}:ssm:${AWS::Region}:...</code>.
	 * @return <code>Fn::Sub</code>.
	 */
	public static Map<String, Object> sub(String value) {
		return Map.of("Fn::Sub", value);
	}

	/**
	 * Creates a logical id from a name, such as a table name.
	 *
	 * @param prefix Prefix, such as <code>Table</code>.
	 * @param name   Name.
	 * @return Logical id: letters and digits only.
	 */
	public static String logicalId(String prefix, String name) {
		StringBuilder id = new StringBuilder(prefix);
		boolean isUpper = true;
		for (char character : name.toCharArray()) {
			if (Character.isLetterOrDigit(character) && (character < 128)) {
				id.append(isUpper ? Character.toUpperCase(character) : character);
				isUpper = false;
			} else {
				isUpper = true;
			}
		}
		return id.toString();
	}

	/**
	 * A resource of the template.
	 */
	public static class Resource {

		private final String type;

		private final Map<String, Object> properties;

		private final List<String> dependsOn = new ArrayList<>();

		private Resource(String type, Map<String, Object> properties) {
			this.type = type;
			this.properties = properties;
		}

		/**
		 * Creates this resource only once another exists.
		 *
		 * @param logicalId Logical id of the other resource.
		 * @return <code>this</code>.
		 */
		public Resource dependsOn(String logicalId) {
			if (!this.dependsOn.contains(logicalId)) {
				this.dependsOn.add(logicalId);
			}
			return this;
		}

		/**
		 * Obtains the resource type, such as <code>AWS::DynamoDB::Table</code>.
		 *
		 * @return Resource type.
		 */
		public String getType() {
			return this.type;
		}

		/**
		 * Obtains the properties. These may be changed, such as by a test to raise
		 * capacity.
		 *
		 * @return Properties.
		 */
		public Map<String, Object> getProperties() {
			return this.properties;
		}
	}

	/**
	 * IAM statement the running application needs.
	 */
	public static class Statement {

		private final List<String> actions;

		private final Object resource;

		private Statement(List<String> actions, Object resource) {
			this.actions = List.copyOf(actions);
			this.resource = resource;
		}

		public List<String> getActions() {
			return this.actions;
		}

		public Object getResource() {
			return this.resource;
		}
	}

	/**
	 * Where the value of a secret comes from. CloudFormation cannot create
	 * secure strings, so secrets are written after the stack.
	 */
	public static enum SecretSource {

		/**
		 * A random key, 32 bytes base64 encoded, made on first deployment and kept,
		 * such as the key encrypting sessions.
		 */
		GENERATED_KEY,

		/**
		 * Given by the developer, from their local secrets file, or by a test, such
		 * as an app secret issued by Google.
		 */
		PROVIDED,

		/**
		 * Written by {@link AfterDeployment} work once the stack exists, such as an
		 * app client's secret copied from Cognito.
		 */
		AFTER_DEPLOYMENT
	}

	/**
	 * A secret the running application needs.
	 */
	public static class SecretRequirement {

		private final String name;

		private final SecretSource source;

		private final String description;

		private SecretRequirement(String name, SecretSource source, String description) {
			this.name = name;
			this.source = source;
			this.description = description;
		}

		/**
		 * Obtains the name, under the secrets path.
		 *
		 * @return Name.
		 */
		public String getName() {
			return this.name;
		}

		public SecretSource getSource() {
			return this.source;
		}

		/**
		 * Obtains what the secret is, in plain words, for the developer.
		 *
		 * @return Description.
		 */
		public String getDescription() {
			return this.description;
		}
	}

	private final Map<String, Resource> resources = new LinkedHashMap<>();

	private final Map<String, SecretRequirement> secrets = new LinkedHashMap<>();

	private String secretsPath = null;

	private final Map<String, Object> settings = new LinkedHashMap<>();

	private final Map<String, AfterDeployment> afterDeployments = new LinkedHashMap<>();

	private final Map<String, EmulatorStandIn> emulatorStandIns = new LinkedHashMap<>();

	private final List<Statement> statements = new ArrayList<>();

	private final Map<String, Object> outputs = new LinkedHashMap<>();

	private final Map<String, String> parameters = new LinkedHashMap<>();

	private final Map<String, Consumer<CloudFormationTemplate>> completions = new LinkedHashMap<>();

	private final Map<Class<?>, Object> parts = new LinkedHashMap<>();

	private int version = 0;

	private int completedVersion = -1;

	/**
	 * Adds a resource.
	 *
	 * @param logicalId  Logical id.
	 * @param type       Resource type, such as <code>AWS::DynamoDB::Table</code>.
	 * @param properties Properties.
	 * @return The {@link Resource}.
	 * @throws IllegalStateException If a different resource has the logical id.
	 */
	public synchronized Resource addResource(String logicalId, String type, Map<String, Object> properties)
			throws IllegalStateException {
		Resource existing = this.resources.get(logicalId);
		if (existing != null) {
			if (existing.type.equals(type) && existing.properties.equals(properties)) {
				return existing; // same resource asked for again
			}
			throw new IllegalStateException("Resource " + logicalId + " is asked for with different settings");
		}
		Resource resource = new Resource(type, new LinkedHashMap<>(properties));
		this.resources.put(logicalId, resource);
		this.version++;
		return resource;
	}

	/**
	 * Allows the running application an IAM action on a resource.
	 *
	 * @param actions  Actions, such as <code>dynamodb:GetItem</code>.
	 * @param resource Resource, such as a <code>Fn::GetAtt</code> of its ARN.
	 */
	public synchronized void allow(List<String> actions, Object resource) {
		for (Statement statement : this.statements) {
			if (statement.actions.equals(actions) && statement.resource.equals(resource)) {
				return;
			}
		}
		this.statements.add(new Statement(actions, resource));
		this.version++;
	}

	/**
	 * Specifies the Parameter Store path the application's secrets are under.
	 *
	 * @param path Path, such as <code>/officecloud/</code>.
	 * @throws IllegalStateException If a different path is already given.
	 */
	public synchronized void secretsPath(String path) throws IllegalStateException {
		if ((this.secretsPath != null) && !this.secretsPath.equals(path)) {
			throw new IllegalStateException("Secrets are under both " + this.secretsPath + " and " + path);
		}
		if (this.secretsPath == null) {
			this.secretsPath = path;
			this.version++;
		}
	}

	/**
	 * Obtains the Parameter Store path the secrets are under.
	 *
	 * @return Path, or <code>null</code> if no secrets module is in use.
	 */
	public synchronized String getSecretsPath() {
		return this.secretsPath;
	}

	/**
	 * Declares a secret the running application needs. Never its value.
	 *
	 * @param name        Name, under the secrets path.
	 * @param source      {@link SecretSource}.
	 * @param description What the secret is, in plain words.
	 * @throws IllegalStateException If the secret is declared with a different
	 *                               source.
	 */
	public synchronized void requireSecret(String name, SecretSource source, String description)
			throws IllegalStateException {
		SecretRequirement existing = this.secrets.get(name);
		if (existing != null) {
			if (existing.source != source) {
				throw new IllegalStateException("Secret " + name + " is declared both " + existing.source + " and "
						+ source);
			}
			return;
		}
		this.secrets.put(name, new SecretRequirement(name, source, description));
		this.version++;
	}

	/**
	 * Obtains the secrets the running application needs.
	 *
	 * @return {@link SecretRequirement} instances.
	 */
	public synchronized List<SecretRequirement> getSecrets() {
		return List.copyOf(this.secrets.values());
	}

	/**
	 * <p>
	 * Adds a setting the running application needs from the stack, such as a user
	 * pool id the stack creates.
	 * <p>
	 * On AWS it reaches the application as an environment variable, named by
	 * {@link AwsDeployment#environmentVariable(String)}. It is also an output of
	 * the stack.
	 *
	 * @param name  Name, such as <code>officecloud.cognito.user.pool.id</code>.
	 * @param value Value, such as a <code>Ref</code>.
	 */
	public synchronized void setting(String name, Object value) {
		Object existing = this.settings.putIfAbsent(name, value);
		if ((existing != null) && !existing.equals(value)) {
			throw new IllegalStateException("Setting " + name + " is given different values");
		}
		if (existing == null) {
			this.version++;
		}
	}

	/**
	 * Obtains the settings.
	 *
	 * @return Settings by name.
	 */
	public synchronized Map<String, Object> getSettings() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.settings));
	}

	/**
	 * Obtains the name of the stack output holding a setting.
	 *
	 * @param name Name of the setting.
	 * @return Name of the output.
	 */
	public static String settingOutput(String name) {
		return logicalId("Setting", name);
	}

	/**
	 * Adds work to do once the stack exists. Added once for each id.
	 *
	 * @param id   Id, so the same work is not added twice.
	 * @param work {@link AfterDeployment}.
	 */
	public synchronized void afterDeployment(String id, AfterDeployment work) {
		if (this.afterDeployments.putIfAbsent(id, work) == null) {
			this.version++;
		}
	}

	/**
	 * Obtains the work to do once the stack exists, in the order added.
	 *
	 * @return {@link AfterDeployment} by id.
	 */
	public synchronized Map<String, AfterDeployment> getAfterDeployments() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.afterDeployments));
	}

	/**
	 * Registers how to create a resource type through the API when deploying to
	 * AWS Emulator, whose CloudFormation does not yet support it.
	 *
	 * @param type    Resource type, such as <code>AWS::DSQL::Cluster</code>.
	 * @param standIn {@link EmulatorStandIn}.
	 */
	public synchronized void emulatorStandIn(String type, EmulatorStandIn standIn) {
		this.emulatorStandIns.putIfAbsent(type, standIn);
	}

	/**
	 * Obtains the emulator stand ins by resource type.
	 *
	 * @return {@link EmulatorStandIn} by resource type.
	 */
	public synchronized Map<String, EmulatorStandIn> getEmulatorStandIns() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.emulatorStandIns));
	}

	/**
	 * Takes a resource out of this template, replacing each reference to it with
	 * what was created in its place. Used on a {@link #copy()} for AWS Emulator.
	 *
	 * @param logicalId Logical id of the resource.
	 * @param created   What <code>Ref</code> gives, under <code>Ref</code>, and
	 *                  each attribute.
	 */
	public synchronized void replaceResource(String logicalId, Map<String, String> created) {
		this.resources.remove(logicalId);
		for (Resource resource : this.resources.values()) {
			resource.properties.replaceAll((key, value) -> substitute(value, logicalId, created));
			resource.dependsOn.remove(logicalId);
		}
		this.settings.replaceAll((key, value) -> substitute(value, logicalId, created));
		this.outputs.replaceAll((key, value) -> substitute(value, logicalId, created));
	}

	private static Object substitute(Object value, String logicalId, Map<String, String> created) {
		if (value instanceof Map) {
			Map<?, ?> map = (Map<?, ?>) value;
			if ((map.size() == 1) && logicalId.equals(map.get("Ref"))) {
				return created.get("Ref");
			}
			Object getAtt = map.get("Fn::GetAtt");
			if ((map.size() == 1) && (getAtt instanceof List) && logicalId.equals(((List<?>) getAtt).get(0))) {
				return created.get(String.valueOf(((List<?>) getAtt).get(1)));
			}
			Map<String, Object> substituted = new LinkedHashMap<>();
			for (Map.Entry<?, ?> entry : map.entrySet()) {
				substituted.put(String.valueOf(entry.getKey()), substitute(entry.getValue(), logicalId, created));
			}
			return substituted;
		} else if (value instanceof List) {
			List<Object> substituted = new ArrayList<>();
			for (Object item : (List<?>) value) {
				substituted.add(substitute(item, logicalId, created));
			}
			return substituted;
		}
		return value;
	}

	/**
	 * Adds a parameter the deployer gives when deploying, such as where the
	 * uploaded code is.
	 *
	 * @param name        Name.
	 * @param description Description.
	 */
	public synchronized void parameter(String name, String description) {
		if (this.parameters.putIfAbsent(name, description) == null) {
			this.version++;
		}
	}

	/**
	 * Obtains the parameters the deployer must give.
	 *
	 * @return Descriptions by parameter name.
	 */
	public synchronized Map<String, String> getParameters() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.parameters));
	}

	/**
	 * <p>
	 * Adds a step that completes the template before it is written or deployed,
	 * for what depends on everything the modules add, such as the running
	 * application's role holding every module's statements. Added once for each
	 * id.
	 * <p>
	 * A step may run more than once, so it sets values rather than adding to
	 * them.
	 *
	 * @param id         Id, so the same step is not added twice.
	 * @param completion Completes the template.
	 */
	public synchronized void beforeWrite(String id, Consumer<CloudFormationTemplate> completion) {
		if (this.completions.putIfAbsent(id, completion) == null) {
			this.version++;
		}
	}

	/**
	 * Runs the steps completing the template, if anything has been added since
	 * they last ran. Done by {@link #toJson()}, and before deploying. Changes made
	 * after completing, such as by {@link #replaceResource(String, Map)}, are kept.
	 */
	public synchronized void complete() {
		if (this.completedVersion == this.version) {
			return; // already complete
		}
		for (Consumer<CloudFormationTemplate> completion : new ArrayList<>(this.completions.values())) {
			completion.accept(this);
		}
		this.completedVersion = this.version;
	}

	/**
	 * Obtains a part of the template that several modules add to, such as the
	 * CloudFront distribution, creating it on first use.
	 *
	 * @param <T>    Type of the part.
	 * @param type   Type of the part.
	 * @param create Creates the part.
	 * @return The part.
	 */
	public synchronized <T> T part(Class<T> type, Supplier<T> create) {
		Object part = this.parts.get(type);
		if (part == null) {
			part = create.get();
			this.parts.put(type, part);
			this.version++;
		}
		return type.cast(part);
	}

	/**
	 * Adds an output.
	 *
	 * @param name  Name.
	 * @param value Value.
	 */
	public synchronized void output(String name, Object value) {
		Object existing = this.outputs.putIfAbsent(name, value);
		if ((existing != null) && !existing.equals(value)) {
			throw new IllegalStateException("Output " + name + " is given different values");
		}
		if (existing == null) {
			this.version++;
		}
	}

	/**
	 * Obtains the resources.
	 *
	 * @return Resources by logical id.
	 */
	public synchronized Map<String, Resource> getResources() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.resources));
	}

	/**
	 * Obtains the IAM statements the running application needs.
	 *
	 * @return {@link Statement} instances.
	 */
	public synchronized List<Statement> getStatements() {
		return List.copyOf(this.statements);
	}

	/**
	 * Copies the template, such as to adjust it for deploying to AWS Emulator
	 * while keeping what the modules described unchanged.
	 *
	 * @return Copy.
	 */
	public synchronized CloudFormationTemplate copy() {
		CloudFormationTemplate copy = new CloudFormationTemplate();
		for (Map.Entry<String, Resource> entry : this.resources.entrySet()) {
			Resource resource = new Resource(entry.getValue().type, new LinkedHashMap<>(entry.getValue().properties));
			resource.dependsOn.addAll(entry.getValue().dependsOn);
			copy.resources.put(entry.getKey(), resource);
		}
		copy.statements.addAll(this.statements);
		copy.outputs.putAll(this.outputs);
		copy.secrets.putAll(this.secrets);
		copy.secretsPath = this.secretsPath;
		copy.settings.putAll(this.settings);
		copy.afterDeployments.putAll(this.afterDeployments);
		copy.emulatorStandIns.putAll(this.emulatorStandIns);
		copy.parameters.putAll(this.parameters);
		copy.completions.putAll(this.completions);
		copy.parts.putAll(this.parts);
		copy.version = this.version;
		return copy;
	}

	/**
	 * Changes the properties of every resource of a type, such as to raise
	 * capacity in tests. Use on a {@link #copy()}.
	 *
	 * @param type   Resource type.
	 * @param change Changes the properties.
	 */
	public synchronized void adjust(String type, Consumer<Map<String, Object>> change) {
		for (Resource resource : this.resources.values()) {
			if (resource.type.equals(type)) {
				change.accept(resource.properties);
			}
		}
	}

	/**
	 * Obtains the version, which changes whenever something is added, so a
	 * deployment knows whether it is up to date.
	 *
	 * @return Version.
	 */
	public synchronized int getVersion() {
		return this.version;
	}

	/**
	 * Indicates whether nothing has been added.
	 *
	 * @return <code>true</code> if empty.
	 */
	public synchronized boolean isEmpty() {
		return this.resources.isEmpty() && this.secrets.isEmpty() && this.statements.isEmpty();
	}

	/**
	 * Writes the template as JSON.
	 *
	 * @return Template as JSON.
	 */
	public synchronized String toJson() {
		this.complete();
		Map<String, Object> template = new LinkedHashMap<>();
		template.put("AWSTemplateFormatVersion", "2010-09-09");
		if (!this.parameters.isEmpty()) {
			Map<String, Object> parameters = new LinkedHashMap<>();
			for (Map.Entry<String, String> entry : this.parameters.entrySet()) {
				Map<String, Object> parameter = new LinkedHashMap<>();
				parameter.put("Type", "String");
				parameter.put("Description", entry.getValue());
				parameters.put(entry.getKey(), parameter);
			}
			template.put("Parameters", parameters);
		}
		Map<String, Object> resources = new LinkedHashMap<>();
		for (Map.Entry<String, Resource> entry : this.resources.entrySet()) {
			Map<String, Object> resource = new LinkedHashMap<>();
			resource.put("Type", entry.getValue().type);
			if (!entry.getValue().dependsOn.isEmpty()) {
				resource.put("DependsOn", entry.getValue().dependsOn);
			}
			resource.put("Properties", entry.getValue().properties);
			resources.put(entry.getKey(), resource);
		}
		template.put("Resources", resources);
		Map<String, Object> outputs = new LinkedHashMap<>();
		for (Map.Entry<String, Object> entry : this.outputs.entrySet()) {
			outputs.put(entry.getKey(), Map.of("Value", entry.getValue()));
		}
		for (Map.Entry<String, Object> entry : this.settings.entrySet()) {
			outputs.put(settingOutput(entry.getKey()), Map.of("Value", entry.getValue()));
		}
		if (!outputs.isEmpty()) {
			template.put("Outputs", outputs);
		}
		StringBuilder json = new StringBuilder();
		Json.write(template, json);
		return json.toString();
	}

	/**
	 * Obtains the IAM policy document for the running application's role.
	 *
	 * @return Policy document, as a JSON ready value.
	 */
	public synchronized Map<String, Object> policyDocument() {
		List<Object> statements = new ArrayList<>();
		for (Statement statement : this.statements) {
			Map<String, Object> json = new LinkedHashMap<>();
			json.put("Effect", "Allow");
			json.put("Action", statement.actions);
			json.put("Resource", statement.resource);
			statements.add(json);
		}
		Map<String, Object> policy = new LinkedHashMap<>();
		policy.put("Version", "2012-10-17");
		policy.put("Statement", statements);
		return policy;
	}

}
