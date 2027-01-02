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

		private final String component;

		private boolean runLocally = true;

		private boolean kept = false;

		private Resource(String type, Map<String, Object> properties, String component) {
			this.type = type;
			this.properties = properties;
			this.component = component;
		}

		/**
		 * <p>
		 * Leaves this resource out when the application runs locally, on AWS
		 * Emulator.
		 * <p>
		 * For the hosting, such as the function, its URL and the distribution,
		 * which run locally by other means. What the function uses, such as its
		 * tables and its log group, is always deployed.
		 *
		 * @return <code>this</code>.
		 */
		public Resource notRunLocally() {
			this.runLocally = false;
			return this;
		}

		/**
		 * Indicates whether this resource is deployed when the application runs
		 * locally.
		 *
		 * @return <code>false</code> if left out locally.
		 */
		public boolean isRunLocally() {
			return this.runLocally;
		}

		/**
		 * <p>
		 * Keeps this resource, with what it holds, once deployed, even when a
		 * later template no longer has it, such as the user pool once the way of
		 * signing in is taken away. The deployer carries it forward from the
		 * stack as deployed. Only removing the whole application deletes it.
		 * <p>
		 * For what holds the person's data that other data is linked to, such as
		 * the people signed in.
		 *
		 * @return <code>this</code>.
		 */
		public Resource kept() {
			this.kept = true;
			return this;
		}

		/**
		 * Indicates whether this resource is kept once deployed.
		 *
		 * @return <code>true</code> if kept.
		 */
		public boolean isKept() {
			return this.kept;
		}

		/**
		 * Obtains the component that added the resource.
		 *
		 * @return Component, or <code>null</code> if not added for a component.
		 */
		public String getComponent() {
			return this.component;
		}

		/**
		 * Obtains the resources this is created after.
		 *
		 * @return Logical ids.
		 */
		public List<String> getDependsOn() {
			return Collections.unmodifiableList(this.dependsOn);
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

		private final String component;

		private Statement(List<String> actions, Object resource, String component) {
			this.actions = List.copyOf(actions);
			this.resource = resource;
			this.component = component;
		}

		/**
		 * Obtains the component the statement is for.
		 *
		 * @return Component, or <code>null</code> if for every component.
		 */
		public String getComponent() {
			return this.component;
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
		 * Written by {@link AfterDeploymentWork} once the stack exists, such as an
		 * app client's secret copied from Cognito.
		 */
		AFTER_DEPLOYMENT
	}

	/**
	 * How a made up value of a {@link SecretSource#PROVIDED} secret is made for
	 * running locally on AWS Emulator, so nothing real is needed until released.
	 * A component says which its secret needs, and a new one is made for each
	 * local run, so nothing is kept between runs.
	 */
	public static enum LocalSecret {

		/**
		 * Random text, such as for a client id or client secret a provider issues.
		 */
		TEXT,

		/**
		 * A P-256 elliptic curve private key in PEM form, such as the key Apple
		 * issues.
		 */
		EC_PRIVATE_KEY;

		private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

		/**
		 * Makes a new made up value.
		 *
		 * @return Made up value, never a real secret.
		 */
		public String make() {
			switch (this) {
			case TEXT:
				byte[] bytes = new byte[24];
				RANDOM.nextBytes(bytes);
				return "local-" + java.util.HexFormat.of().formatHex(bytes);
			case EC_PRIVATE_KEY:
				try {
					java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
					generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"), RANDOM);
					byte[] encoded = generator.generateKeyPair().getPrivate().getEncoded();
					return "-----BEGIN PRIVATE KEY-----\n"
							+ java.util.Base64.getMimeEncoder(64, "\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
									.encodeToString(encoded)
							+ "\n-----END PRIVATE KEY-----";
				} catch (java.security.GeneralSecurityException ex) {
					throw new IllegalStateException("Unable to make a local private key", ex);
				}
			default:
				throw new IllegalStateException("Unknown local secret " + this);
			}
		}
	}

	/**
	 * A secret the running application needs.
	 */
	public static class SecretRequirement {

		private final String name;

		private final SecretSource source;

		private final String description;

		private final LocalSecret local;

		/**
		 * Components declaring it: the first provides it, the rest reuse it.
		 */
		private final List<String> components;

		private SecretRequirement(String name, SecretSource source, String description, LocalSecret local,
				List<String> components) {
			this.name = name;
			this.source = source;
			this.description = description;
			this.local = local;
			this.components = List.copyOf(components);
		}

		/**
		 * Obtains the components declaring the secret: the first provides it, and
		 * any after reuse it. So once none declares it, it is no longer used.
		 *
		 * @return Names of the components, none when declared outside a component.
		 */
		public List<String> getComponents() {
			return this.components;
		}

		/**
		 * Obtains how a made up value is made for running locally.
		 *
		 * @return {@link LocalSecret}, or <code>null</code> when none is made.
		 */
		public LocalSecret getLocal() {
			return this.local;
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

	/**
	 * Components needing each setting.
	 */
	private final Map<String, java.util.Set<String>> settingComponents = new LinkedHashMap<>();

	/**
	 * Component being added for, such as while loading its definition.
	 */
	private String component = null;

	private final Map<String, AfterDeploymentWork> afterDeployments = new LinkedHashMap<>();

	/**
	 * Seed data loaded when run locally, by id.
	 */
	private final Map<String, Seed> seeds = new LinkedHashMap<>();

	private final Map<String, LocalStandIn> localStandIns = new LinkedHashMap<>();

	/**
	 * Ways an administrator of the live application is made, by id.
	 */
	private final Map<String, AdministratorWay> administratorWays = new LinkedHashMap<>();

	/**
	 * Where sessions are looked in when run locally, by id.
	 */
	private final Map<String, SessionLookup> sessionLookups = new LinkedHashMap<>();

	/**
	 * Where a person signs in with a user name and password, by id.
	 */
	private final Map<String, SignIn> signIns = new LinkedHashMap<>();

	private final Map<String, EmulatorStandIn> emulatorStandIns = new LinkedHashMap<>();

	private final List<Statement> statements = new ArrayList<>();

	private final Map<String, Object> outputs = new LinkedHashMap<>();

	private final Map<String, String> parameters = new LinkedHashMap<>();

	private final Map<String, String> parameterDefaults = new LinkedHashMap<>();

	/**
	 * Names of the parameters the deployer makes a random secret for.
	 */
	private final java.util.Set<String> generatedParameters = new java.util.LinkedHashSet<>();

	private final List<Upload> uploads = new ArrayList<>();

	private final Map<String, Consumer<CloudFormationTemplate>> completions = new LinkedHashMap<>();

	private final Map<Class<?>, Object> parts = new LinkedHashMap<>();

	private int version = 0;

	private int completedVersion = -1;

	/**
	 * Key of the application's own stack, in the application's Region.
	 */
	public static final String MAIN_STACK = "Main";

	/**
	 * Key of a resource's <code>Metadata</code> marking it kept, so the deployer
	 * carries it forward from the stack as deployed. See {@link Resource#kept()}.
	 */
	public static final String KEPT_METADATA = "OfficeCloud::Kept";

	/**
	 * Region of resources AWS creates only there, such as a web ACL for
	 * CloudFront.
	 */
	public static final String US_EAST_1 = "us-east-1";

	/**
	 * An input of a stack: a parameter given the output of another stack.
	 */
	public static class StackInput {

		private final String parameter;

		private final String stack;

		private final String output;

		private StackInput(String parameter, String stack, String output) {
			this.parameter = parameter;
			this.stack = stack;
			this.output = output;
		}

		/**
		 * Obtains the parameter given the value.
		 *
		 * @return Parameter name.
		 */
		public String getParameter() {
			return this.parameter;
		}

		/**
		 * Obtains the key of the stack the value comes from.
		 *
		 * @return Stack key.
		 */
		public String getStack() {
			return this.stack;
		}

		/**
		 * Obtains the output of that stack giving the value.
		 *
		 * @return Output name.
		 */
		public String getOutput() {
			return this.output;
		}
	}

	/**
	 * Application's template, for a related stack. <code>null</code> for the
	 * application's own.
	 */
	private final CloudFormationTemplate main;

	private final String stackKey;

	private final String region;

	private final Map<String, CloudFormationTemplate> stacks = new LinkedHashMap<>();

	private final List<StackInput> inputs = new ArrayList<>();

	/**
	 * Changes in related stacks, so the application's template knows it changed.
	 */
	private final java.util.concurrent.atomic.AtomicInteger stackVersions = new java.util.concurrent.atomic.AtomicInteger();

	/**
	 * Instantiate the application's template.
	 */
	public CloudFormationTemplate() {
		this(null, MAIN_STACK, null);
	}

	private CloudFormationTemplate(CloudFormationTemplate main, String stackKey, String region) {
		this.main = main;
		this.stackKey = stackKey;
		this.region = region;
	}

	/**
	 * Records a change.
	 */
	private void changed() {
		this.version++;
		if (this.main != null) {
			this.main.stackVersions.incrementAndGet();
		}
	}

	/**
	 * <p>
	 * Obtains a related stack, deployed with the application's, creating it on
	 * first use. Used for resources AWS creates only in one Region, such as a web
	 * ACL for CloudFront in <code>us-east-1</code>.
	 * <p>
	 * Stacks pass values to each other through {@link #input(String, String)},
	 * which also orders their deployment.
	 *
	 * @param key    Key of the stack, letters and digits only.
	 * @param region Region of the stack.
	 * @return Template of the stack.
	 * @throws IllegalStateException If not the application's template, or the
	 *                               stack is in another Region.
	 */
	public synchronized CloudFormationTemplate stack(String key, String region) throws IllegalStateException {
		if (this.main != null) {
			throw new IllegalStateException("Related stacks are added to the application's template");
		}
		if (!key.matches("[A-Za-z][A-Za-z0-9]*") || MAIN_STACK.equals(key)) {
			throw new IllegalArgumentException("Invalid stack key " + key);
		}
		CloudFormationTemplate stack = this.stacks.get(key);
		if (stack == null) {
			stack = new CloudFormationTemplate(this, key, region);
			this.stacks.put(key, stack);
			this.changed();
		} else if (!stack.region.equals(region)) {
			throw new IllegalStateException("Stack " + key + " is in both " + stack.region + " and " + region);
		}
		return stack;
	}

	/**
	 * Obtains the related stacks.
	 *
	 * @return Templates of the related stacks, by key.
	 */
	public synchronized Map<String, CloudFormationTemplate> getStacks() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.stacks));
	}

	/**
	 * Obtains the key of this template's stack.
	 *
	 * @return {@link #MAIN_STACK} for the application's own.
	 */
	public String getStackKey() {
		return this.stackKey;
	}

	/**
	 * Obtains the Region of this template's stack.
	 *
	 * @return Region, or empty for the application's Region.
	 */
	public java.util.Optional<String> getRegion() {
		return java.util.Optional.ofNullable(this.region);
	}

	/**
	 * Takes a value from the output of another stack, as a parameter the deployer
	 * gives. The other stack is then deployed first.
	 *
	 * @param stack  Key of the other stack, such as {@link #MAIN_STACK}.
	 * @param output Output of the other stack.
	 * @return <code>Ref</code> to the parameter.
	 */
	public synchronized Map<String, Object> input(String stack, String output) {
		String parameter = logicalId("Input", stack + " " + output);
		for (StackInput existing : this.inputs) {
			if (existing.parameter.equals(parameter)) {
				return ref(parameter);
			}
		}
		this.inputs.add(new StackInput(parameter, stack, output));
		this.parameter(parameter, "Output " + output + " of stack " + stack);
		return ref(parameter);
	}

	/**
	 * Obtains the parameters given the outputs of other stacks.
	 *
	 * @return {@link StackInput} instances.
	 */
	public synchronized List<StackInput> getInputs() {
		return List.copyOf(this.inputs);
	}

	/**
	 * Obtains every stack, the application's and the related ones, in the order
	 * to deploy them, so each stack's inputs are deployed before it.
	 *
	 * @return Templates in deployment order.
	 * @throws IllegalStateException If stacks need each other's outputs.
	 */
	public synchronized List<CloudFormationTemplate> getDeploymentOrder() throws IllegalStateException {
		if (this.main != null) {
			return this.main.getDeploymentOrder();
		}
		Map<String, CloudFormationTemplate> all = new LinkedHashMap<>();
		all.put(MAIN_STACK, this);
		all.putAll(this.stacks);
		List<CloudFormationTemplate> order = new ArrayList<>();
		List<String> visiting = new ArrayList<>();
		for (String key : all.keySet()) {
			this.order(key, all, order, visiting);
		}
		return order;
	}

	private void order(String key, Map<String, CloudFormationTemplate> all, List<CloudFormationTemplate> order,
			List<String> visiting) {
		CloudFormationTemplate stack = all.get(key);
		if (stack == null) {
			throw new IllegalStateException("No stack " + key);
		}
		if (order.contains(stack)) {
			return;
		}
		if (visiting.contains(key)) {
			throw new IllegalStateException("Stacks need each other's outputs: " + visiting + " and " + key);
		}
		visiting.add(key);
		for (StackInput input : stack.getInputs()) {
			this.order(input.stack, all, order, visiting);
		}
		visiting.remove(key);
		order.add(stack);
	}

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
		Resource resource = new Resource(type, new LinkedHashMap<>(properties), this.component);
		this.resources.put(logicalId, resource);
		this.changed();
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
			if (statement.actions.equals(actions) && statement.resource.equals(resource)
					&& java.util.Objects.equals(statement.component, this.component)) {
				return;
			}
		}
		this.statements.add(new Statement(actions, resource, this.component));
		this.changed();
	}

	/**
	 * Stands in a secrets path for the application's name, so each application
	 * of an account keeps its secrets apart, and only its own are removed.
	 */
	public static final String APPLICATION_TOKEN = "{application}";

	/**
	 * Setting giving the running application the path its secrets are under,
	 * once the application's name is filled in.
	 */
	public static final String SECRETS_PATH_SETTING = "officecloud.secrets.path";

	/**
	 * Fills in the application's name in a secrets path, ending it with
	 * <code>/</code>.
	 *
	 * @param path        Path, such as <code>/officecloud/{application}/</code>.
	 * @param application Name of the application, which is the name of its main
	 *                    stack.
	 * @return Path, such as <code>/officecloud/shop/</code>.
	 */
	public static String secretsPath(String path, String application) {
		String filled = path.replace(APPLICATION_TOKEN, application);
		return filled.endsWith("/") ? filled : filled + "/";
	}

	/**
	 * Indicates whether a secrets path is the application's own, so whatever is
	 * under it is the application's alone.
	 *
	 * @param path Path.
	 * @return <code>true</code> if the application's own.
	 */
	public static boolean isApplicationSecretsPath(String path) {
		return (path != null) && path.contains(APPLICATION_TOKEN);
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
			this.changed();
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
		this.requireSecret(name, source, description, null);
	}

	/**
	 * Declares a secret the running application needs, with how a made up value
	 * is made for it when running locally. Never its value.
	 *
	 * @param name        Name, under the secrets path.
	 * @param source      {@link SecretSource}.
	 * @param description What the secret is, in plain words.
	 * @param local       {@link LocalSecret} for a
	 *                    {@link SecretSource#PROVIDED} secret, or
	 *                    <code>null</code> for none.
	 * @throws IllegalStateException If the secret is declared with a different
	 *                               source.
	 */
	public synchronized void requireSecret(String name, SecretSource source, String description, LocalSecret local)
			throws IllegalStateException {
		if ((local != null) && (source != SecretSource.PROVIDED)) {
			throw new IllegalStateException("Only a provided secret is made up locally, not " + name);
		}
		SecretRequirement existing = this.secrets.get(name);
		String component = this.getComponent();
		if (existing != null) {
			if (existing.source != source) {
				throw new IllegalStateException("Secret " + name + " is declared both " + existing.source + " and "
						+ source);
			}
			if ((component != null) && !existing.components.contains(component)) {
				// Reused by another component
				List<String> components = new ArrayList<>(existing.components);
				components.add(component);
				this.secrets.put(name, new SecretRequirement(name, existing.source, existing.description,
						(existing.local != null) ? existing.local : local, components));
				this.changed();
			}
			return;
		}
		this.secrets.put(name, new SecretRequirement(name, source, description, local,
				(component == null) ? List.of() : List.of(component)));
		this.changed();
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
			this.changed();
		}
		if ((this.component != null)
				&& this.settingComponents.computeIfAbsent(name, (key) -> new java.util.LinkedHashSet<>())
						.add(this.component)) {
			this.changed();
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
	 * Obtains the settings a component needs.
	 *
	 * @param component Component. <code>null</code> for every setting.
	 * @return Settings by name.
	 */
	public synchronized Map<String, Object> getSettings(String component) {
		Map<String, Object> settings = new LinkedHashMap<>();
		for (Map.Entry<String, Object> setting : this.settings.entrySet()) {
			java.util.Set<String> components = this.settingComponents.get(setting.getKey());
			if ((component == null) || (components == null) || components.contains(component)) {
				settings.put(setting.getKey(), setting.getValue());
			}
		}
		return Collections.unmodifiableMap(settings);
	}

	/**
	 * Obtains the components needing a setting.
	 *
	 * @param name Name of the setting.
	 * @return Components, empty if not added for a component.
	 */
	public synchronized java.util.Set<String> getSettingComponents(String name) {
		java.util.Set<String> components = this.settingComponents.get(name);
		return (components == null) ? java.util.Set.of() : java.util.Set.copyOf(components);
	}

	/**
	 * Specifies the component what is added next is for, such as while loading
	 * the component's definition, so each application's role holds only its own
	 * statements.
	 *
	 * @param component Component. <code>null</code> for none.
	 */
	public synchronized void setComponent(String component) {
		this.component = component;
	}

	/**
	 * Obtains the component what is added is for.
	 *
	 * @return Component, or <code>null</code> if none.
	 */
	public synchronized String getComponent() {
		return (this.main != null) ? this.main.getComponent() : this.component;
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
	 * Adds work to do once the stack exists, as data run by the
	 * {@link AfterDeploymentType} of its type. Added once for each id.
	 *
	 * @param id       Id, so the same work is not added twice.
	 * @param type     Type of the work, such as <code>s3-cors</code>.
	 * @param settings Settings of the work: text, numbers, true or false, and
	 *                 lists and maps of these.
	 */
	public synchronized void afterDeployment(String id, String type, Map<String, Object> settings) {
		this.afterDeployment(new AfterDeploymentWork(id, type, settings, this.getComponent()));
	}

	/**
	 * Adds work to do once the stack exists. Added once for each id.
	 *
	 * @param work {@link AfterDeploymentWork}.
	 */
	public synchronized void afterDeployment(AfterDeploymentWork work) {
		if (this.afterDeployments.putIfAbsent(work.getId(), work) == null) {
			this.changed();
		}
	}

	/**
	 * Obtains the work to do once the stack exists, in the order added.
	 *
	 * @return {@link AfterDeploymentWork} by id.
	 */
	public synchronized Map<String, AfterDeploymentWork> getAfterDeployments() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.afterDeployments));
	}

	/**
	 * Adds seed data a part loads when the application runs locally, as data,
	 * loaded by the {@link SeedType} of its type. Added once for each id.
	 *
	 * @param id       Id, so the same seed is not added twice.
	 * @param type     Type of the seed, such as <code>store</code>.
	 * @param settings Settings of the seed: text, numbers, true or false, and
	 *                 lists and maps of these.
	 */
	public synchronized void seed(String id, String type, Map<String, Object> settings) {
		this.seed(new Seed(id, type, settings, this.getComponent()));
	}

	/**
	 * Adds seed data loaded when the application runs locally. Added once for
	 * each id.
	 *
	 * @param seed {@link Seed}.
	 */
	public synchronized void seed(Seed seed) {
		if (this.seeds.putIfAbsent(seed.getId(), seed) == null) {
			this.changed();
		}
	}

	/**
	 * Obtains the seed data loaded when the application runs locally, in the
	 * order added.
	 *
	 * @return {@link Seed} by id.
	 */
	public synchronized Map<String, Seed> getSeeds() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.seeds));
	}

	/**
	 * Adds a stand in a part needs when the application runs locally, for a
	 * service AWS Emulator does not serve, as data, started by the
	 * {@link LocalStandInType} of its type. Added once for each id.
	 *
	 * @param id       Id, so the same stand in is not added twice.
	 * @param type     Type of the stand in, such as <code>cognito-sign-in</code>.
	 * @param settings Settings of the stand in: text, numbers, true or false, and
	 *                 lists and maps of these.
	 */
	public synchronized void localStandIn(String id, String type, Map<String, Object> settings) {
		this.localStandIn(new LocalStandIn(id, type, settings, this.getComponent()));
	}

	/**
	 * Adds a stand in for running locally. Added once for each id.
	 *
	 * @param standIn {@link LocalStandIn}.
	 */
	public synchronized void localStandIn(LocalStandIn standIn) {
		if (this.localStandIns.putIfAbsent(standIn.getId(), standIn) == null) {
			this.changed();
		}
	}

	/**
	 * Obtains the stands in for running locally, in the order added.
	 *
	 * @return {@link LocalStandIn} by id.
	 */
	public synchronized Map<String, LocalStandIn> getLocalStandIns() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.localStandIns));
	}

	/**
	 * Adds a way an administrator of the live application is made, as data.
	 * Added once for each id.
	 *
	 * @param id         Id, such as <code>google</code>.
	 * @param label      What the person reads, such as <code>Google</code>.
	 * @param signInPath Path to sign in at in the web window, or <code>null</code>
	 *                   for the fields of its work.
	 * @param work       Type of the work after deployment making the
	 *                   administrator.
	 * @param settings   Settings given the work, over its own.
	 */
	public synchronized void administratorWay(String id, String label, String signInPath, String work,
			Map<String, Object> settings) {
		this.administratorWay(new AdministratorWay(id, label, signInPath, work, settings, this.getComponent()));
	}

	/**
	 * Adds a way an administrator is made. Added once for each id.
	 *
	 * @param way {@link AdministratorWay}.
	 */
	public synchronized void administratorWay(AdministratorWay way) {
		if (this.administratorWays.putIfAbsent(way.getId(), way) == null) {
			this.changed();
		}
	}

	/**
	 * Obtains the ways an administrator is made, in the order added.
	 *
	 * @return {@link AdministratorWay} by id.
	 */
	public synchronized Map<String, AdministratorWay> getAdministratorWays() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.administratorWays));
	}

	/**
	 * Adds where a part keeps its sessions, as data, looked in by the
	 * {@link SessionLookupType} of its type when the application runs locally.
	 * Added once for each id.
	 *
	 * @param id       Id, so the same lookup is not added twice.
	 * @param type     Type of the sessions, such as <code>cognito-sessions</code>.
	 * @param settings Settings of the lookup: text, numbers, true or false, and
	 *                 lists and maps of these.
	 */
	public synchronized void sessionLookup(String id, String type, Map<String, Object> settings) {
		this.sessionLookup(new SessionLookup(id, type, settings, this.getComponent()));
	}

	/**
	 * Adds where a part keeps its sessions. Added once for each id.
	 *
	 * @param lookup {@link SessionLookup}.
	 */
	public synchronized void sessionLookup(SessionLookup lookup) {
		if (this.sessionLookups.putIfAbsent(lookup.getId(), lookup) == null) {
			this.changed();
		}
	}

	/**
	 * Obtains where sessions are looked in when the application runs locally,
	 * in the order added.
	 *
	 * @return {@link SessionLookup} by id.
	 */
	public synchronized Map<String, SessionLookup> getSessionLookups() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.sessionLookups));
	}

	/**
	 * Adds where the application signs a person in with a user name and
	 * password, so a tool running it locally can sign in a seed user. Added once
	 * for each id.
	 *
	 * @param id   Id, so the same sign in is not added twice.
	 * @param path Path of the endpoint signing in, such as
	 *             <code>/api/auth/login</code>.
	 */
	public synchronized void signIn(String id, String path) {
		this.signIn(new SignIn(id, path, this.getComponent()));
	}

	/**
	 * Adds where the application signs a person in. Added once for each id.
	 *
	 * @param signIn {@link SignIn}.
	 */
	public synchronized void signIn(SignIn signIn) {
		if (this.signIns.putIfAbsent(signIn.getId(), signIn) == null) {
			this.changed();
		}
	}

	/**
	 * Obtains where the application signs a person in, in the order added.
	 *
	 * @return {@link SignIn} by id.
	 */
	public synchronized Map<String, SignIn> getSignIns() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.signIns));
	}

	/**
	 * Obtains the resources of this template left out when the application runs
	 * locally.
	 *
	 * @return Logical ids, in the order added.
	 */
	public synchronized List<String> getNotRunLocally() {
		List<String> ids = new ArrayList<>();
		for (Map.Entry<String, Resource> entry : this.resources.entrySet()) {
			if (!entry.getValue().runLocally) {
				ids.add(entry.getKey());
			}
		}
		return ids;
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
			this.changed();
		}
	}

	/**
	 * Adds a parameter the deployer may give, used as given until then, such as
	 * a value only known once the stack exists.
	 *
	 * @param name         Name.
	 * @param description  Description.
	 * @param defaultValue Value until the deployer gives one.
	 * @throws IllegalStateException If given a different default.
	 */
	public synchronized void parameter(String name, String description, String defaultValue)
			throws IllegalStateException {
		this.parameter(name, description);
		String existing = this.parameterDefaults.putIfAbsent(name, defaultValue);
		if ((existing != null) && !existing.equals(defaultValue)) {
			throw new IllegalStateException("Parameter " + name + " is given different defaults");
		}
		if (existing == null) {
			this.changed();
		}
	}

	/**
	 * Adds a parameter whose value is a random secret, made by the deployer on
	 * the first deployment and given the same again on each after. It is never
	 * shown by CloudFormation, so it must not be put where it may be read, such
	 * as a description or an output.
	 *
	 * @param name        Name.
	 * @param description Description.
	 * @throws IllegalStateException If the parameter is already given otherwise.
	 */
	public synchronized void generatedParameter(String name, String description) throws IllegalStateException {
		if (this.generatedParameters.contains(name)) {
			return; // same parameter added again
		}
		if (this.parameters.containsKey(name)) {
			throw new IllegalStateException("Parameter " + name + " is already given by other means");
		}
		this.generatedParameters.add(name);
		this.parameter(name, description);
	}

	/**
	 * Obtains the names of the parameters the deployer makes a random secret for.
	 *
	 * @return Names.
	 */
	public synchronized java.util.Set<String> getGeneratedParameters() {
		return Collections.unmodifiableSet(new java.util.LinkedHashSet<>(this.generatedParameters));
	}

	/**
	 * Adds what the deployer uploads from the component's built artifact. Added
	 * once.
	 *
	 * @param type     Type, {@link Upload#LAMBDA_CODE} or {@link Upload#FILES}.
	 * @param settings Settings of the type.
	 */
	public synchronized void upload(String type, Map<String, Object> settings) {
		this.upload(new Upload(type, settings, this.getComponent()));
	}

	/**
	 * Adds what the deployer uploads. Added once.
	 *
	 * @param upload {@link Upload}.
	 */
	public synchronized void upload(Upload upload) {
		if (!this.uploads.contains(upload)) {
			this.uploads.add(upload);
			this.changed();
		}
	}

	/**
	 * Obtains what the deployer uploads, in the order added.
	 *
	 * @return {@link Upload} instances.
	 */
	public synchronized List<Upload> getUploads() {
		return List.copyOf(this.uploads);
	}

	/**
	 * Obtains the values parameters have until the deployer gives one.
	 *
	 * @return Default values by parameter name.
	 */
	public synchronized Map<String, String> getParameterDefaults() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.parameterDefaults));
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
			this.changed();
		}
	}

	/**
	 * Runs the steps completing the template, if anything has been added since
	 * they last ran. Done by {@link #toJson()}, and before deploying. Changes made
	 * after completing, such as by {@link #replaceResource(String, Map)}, are kept.
	 */
	public void complete() {
		if (this.main != null) {
			this.main.complete(); // completes the related stacks too
			return;
		}
		synchronized (this) {
			if (this.completedVersion == this.getVersion()) {
				return; // already complete
			}
			this.runCompletions();
			for (CloudFormationTemplate stack : new ArrayList<>(this.stacks.values())) {
				stack.runCompletions();
			}
			this.completedVersion = this.getVersion();
		}
	}

	/**
	 * Runs this template's own completing steps.
	 */
	private synchronized void runCompletions() {
		for (Consumer<CloudFormationTemplate> completion : new ArrayList<>(this.completions.values())) {
			completion.accept(this);
		}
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
			this.changed();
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
			this.changed();
		}
	}

	/**
	 * Obtains the outputs.
	 *
	 * @return Outputs by name.
	 */
	public synchronized Map<String, Object> getOutputs() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.outputs));
	}

	/**
	 * Obtains the parts several modules add to.
	 *
	 * @return Parts.
	 */
	public synchronized List<Object> getParts() {
		return List.copyOf(this.parts.values());
	}

	/**
	 * Obtains the ids of the steps completing the template.
	 *
	 * @return Ids.
	 */
	public synchronized List<String> getCompletionIds() {
		return List.copyOf(this.completions.keySet());
	}

	/**
	 * Indicates whether the template has been completed, so holds what completing
	 * works out, not only what was added.
	 *
	 * @return <code>true</code> if completed.
	 */
	public synchronized boolean isCompleted() {
		return (this.main != null) ? this.main.isCompleted() : (this.completedVersion >= 0);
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
		if (this.main != null) {
			throw new IllegalStateException("Copy the application's template, which copies its related stacks");
		}
		CloudFormationTemplate copy = this.copyInto(new CloudFormationTemplate());
		for (Map.Entry<String, CloudFormationTemplate> stack : this.stacks.entrySet()) {
			copy.stacks.put(stack.getKey(), stack.getValue().copyInto(
					new CloudFormationTemplate(copy, stack.getKey(), stack.getValue().region)));
		}
		copy.stackVersions.set(this.stackVersions.get());
		return copy;
	}

	/**
	 * Copies this template's own content into another.
	 *
	 * @param copy Template to copy into.
	 * @return The copy.
	 */
	private synchronized CloudFormationTemplate copyInto(CloudFormationTemplate copy) {
		for (Map.Entry<String, Resource> entry : this.resources.entrySet()) {
			Resource resource = new Resource(entry.getValue().type, new LinkedHashMap<>(entry.getValue().properties),
					entry.getValue().component);
			resource.dependsOn.addAll(entry.getValue().dependsOn);
			resource.runLocally = entry.getValue().runLocally;
			resource.kept = entry.getValue().kept;
			copy.resources.put(entry.getKey(), resource);
		}
		copy.statements.addAll(this.statements);
		copy.outputs.putAll(this.outputs);
		copy.secrets.putAll(this.secrets);
		copy.secretsPath = this.secretsPath;
		copy.settings.putAll(this.settings);
		for (Map.Entry<String, java.util.Set<String>> entry : this.settingComponents.entrySet()) {
			copy.settingComponents.put(entry.getKey(), new java.util.LinkedHashSet<>(entry.getValue()));
		}
		copy.component = this.component;
		copy.afterDeployments.putAll(this.afterDeployments);
		copy.seeds.putAll(this.seeds);
		copy.localStandIns.putAll(this.localStandIns);
		copy.administratorWays.putAll(this.administratorWays);
		copy.sessionLookups.putAll(this.sessionLookups);
		copy.signIns.putAll(this.signIns);
		copy.emulatorStandIns.putAll(this.emulatorStandIns);
		copy.parameters.putAll(this.parameters);
		copy.parameterDefaults.putAll(this.parameterDefaults);
		copy.uploads.addAll(this.uploads);
		copy.completions.putAll(this.completions);
		copy.parts.putAll(this.parts);
		copy.inputs.addAll(this.inputs);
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
		return this.version + this.stackVersions.get();
	}

	/**
	 * Indicates whether nothing has been added.
	 *
	 * @return <code>true</code> if empty.
	 */
	public synchronized boolean isEmpty() {
		for (CloudFormationTemplate stack : this.stacks.values()) {
			if (!stack.isEmpty()) {
				return false;
			}
		}
		return this.resources.isEmpty() && this.secrets.isEmpty() && this.statements.isEmpty();
	}

	/**
	 * Writes the template as JSON.
	 *
	 * @return Template as JSON.
	 */
	public String toJson() {
		this.complete();
		return this.writeJson();
	}

	/**
	 * Writes this template, once completed, as JSON.
	 *
	 * @return Template as JSON.
	 */
	private synchronized String writeJson() {
		Map<String, Object> template = new LinkedHashMap<>();
		template.put("AWSTemplateFormatVersion", "2010-09-09");
		if (!this.parameters.isEmpty()) {
			Map<String, Object> parameters = new LinkedHashMap<>();
			for (Map.Entry<String, String> entry : this.parameters.entrySet()) {
				Map<String, Object> parameter = new LinkedHashMap<>();
				parameter.put("Type", "String");
				parameter.put("Description", entry.getValue());
				String defaultValue = this.parameterDefaults.get(entry.getKey());
				if (defaultValue != null) {
					parameter.put("Default", defaultValue);
				}
				if (this.generatedParameters.contains(entry.getKey())) {
					parameter.put("NoEcho", true);
				}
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
			if (entry.getValue().kept) {
				resource.put("Metadata", Map.of(KEPT_METADATA, true));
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
		return this.policyDocument(null);
	}

	/**
	 * Obtains the IAM policy document for a component's role: the statements
	 * added for it, and those added for every component.
	 *
	 * @param component Component. <code>null</code> for every statement.
	 * @return Policy document, as a JSON ready value.
	 */
	public synchronized Map<String, Object> policyDocument(String component) {
		List<Object> statements = new ArrayList<>();
		for (Statement statement : this.statements) {
			if ((component != null) && (statement.component != null) && !statement.component.equals(component)) {
				continue; // another component's
			}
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
