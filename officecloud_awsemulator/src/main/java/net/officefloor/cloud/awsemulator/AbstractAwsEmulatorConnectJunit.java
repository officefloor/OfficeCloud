package net.officefloor.cloud.awsemulator;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

import net.officefloor.cloud.cloudformation.AfterDeploymentWork;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.EmulatorStandIn;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;
import software.amazon.awssdk.core.client.config.SdkAdvancedClientOption;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.profiles.Profile;
import software.amazon.awssdk.profiles.ProfileFile;
import software.amazon.awssdk.profiles.ProfileProperty;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudformation.CloudFormationClient;
import software.amazon.awssdk.services.cloudformation.model.Capability;
import software.amazon.awssdk.services.cloudformation.model.CloudFormationException;
import software.amazon.awssdk.services.cloudformation.model.Output;
import software.amazon.awssdk.services.cloudformation.model.Stack;
import software.amazon.awssdk.services.cloudformation.model.StackEvent;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException;
import software.amazon.awssdk.services.ssm.model.ParameterType;

/**
 * <p>
 * Connects to a running AWS Emulator.
 * <p>
 * The emulator writes new credentials and a new certificate on every start,
 * under <code>~/.aws/emulator/&lt;port&gt;/</code>. These are read on start, so
 * clients only ever trust this run's certificate. The JVM trust store is not
 * changed, so other HTTPS calls are unaffected.
 *
 * @author Daniel Sagenschneider
 */
public class AbstractAwsEmulatorConnectJunit {

	/**
	 * Default AWS Emulator port.
	 */
	public static final int DEFAULT_PORT = 9297;

	/**
	 * Default number of ports for resource endpoints, such as a DSQL cluster.
	 */
	public static final int DEFAULT_LISTENER_PORT_COUNT = 10;

	/**
	 * Default seconds to wait for the emulator to be ready.
	 */
	public static final int DEFAULT_START_TIMEOUT = 120;

	/**
	 * The {@link Region} used. The emulator keeps one Region per running
	 * emulator, so a single Region is always used.
	 */
	public static final Region REGION = Region.US_EAST_1;

	/**
	 * Account identifier of every emulator.
	 */
	public static final String ACCOUNT_ID = "000000000000";

	/**
	 * System property that, when <code>false</code>, skips starting the
	 * emulator.
	 */
	public static final String AVAILABLE_SYSTEM_PROPERTY = "officecloud.emulator.available";

	/**
	 * Environment variable that, when <code>false</code>, skips starting the
	 * emulator.
	 */
	public static final String AVAILABLE_ENVIRONMENT_VARIABLE = "OFFICECLOUD_EMULATOR_AVAILABLE";

	/**
	 * Name of the certificate file written by the emulator.
	 */
	public static final String CA_FILE_NAME = "ca.pem";

	/**
	 * Name of the credentials file written by the emulator.
	 */
	public static final String CREDENTIALS_FILE_NAME = "emulator_credentials";

	/**
	 * Name of the config file written by the emulator.
	 */
	public static final String CONFIG_FILE_NAME = "config";

	/**
	 * Name of the Java trust store file written by the emulator. Not used, as it
	 * would replace the JDK's trust store.
	 */
	public static final String TRUST_STORE_FILE_NAME = "truststore.p12";

	/**
	 * Indicates if AWS Emulator tests are to be skipped.
	 *
	 * @return <code>true</code> to skip AWS Emulator tests.
	 */
	public static boolean isSkipAwsEmulator() {
		String value = System.getProperty(AVAILABLE_SYSTEM_PROPERTY);
		if (value == null) {
			value = System.getenv(AVAILABLE_ENVIRONMENT_VARIABLE);
		}
		return "false".equalsIgnoreCase(value);
	}

	/**
	 * Obtains the directory the emulator writes its files to for the port.
	 *
	 * @param port Port.
	 * @return Directory of the emulator's files.
	 */
	public static Path getEmulatorDirectory(int port) {
		return Path.of(System.getProperty("user.home"), ".aws", "emulator", String.valueOf(port));
	}

	/**
	 * <p>
	 * Configuration.
	 * <p>
	 * Follows the builder pattern.
	 */
	public static class Configuration {

		/**
		 * Port.
		 */
		private int port = DEFAULT_PORT;

		/**
		 * Start timeout in seconds.
		 */
		private int startTimeout = DEFAULT_START_TIMEOUT;

		/**
		 * Number of ports for resource endpoints.
		 */
		private int listenerPortCount = DEFAULT_LISTENER_PORT_COUNT;

		/**
		 * <p>
		 * Specifies the number of ports for resource endpoints, such as a DSQL
		 * cluster. They follow the emulator's port.
		 * <p>
		 * Each resource with an endpoint takes one port, in the order created.
		 * 
		 * @param listenerPortCount Number of ports.
		 * @return <code>this</code>.
		 */
		public Configuration listenerPortCount(int listenerPortCount) {
			this.listenerPortCount = listenerPortCount;
			return this;
		}

		/**
		 * Specifies the port.
		 *
		 * @param port Port.
		 * @return <code>this</code>.
		 */
		public Configuration port(int port) {
			this.port = port;
			return this;
		}

		/**
		 * Specifies the start timeout.
		 *
		 * @param startTimeout Start timeout in seconds.
		 * @return <code>this</code>.
		 */
		public Configuration startTimeout(int startTimeout) {
			this.startTimeout = startTimeout;
			return this;
		}
	}

	/**
	 * {@link Configuration}.
	 */
	protected final Configuration configuration;

	/**
	 * Makes generated keys.
	 */
	private static final SecureRandom RANDOM = new SecureRandom();

	/**
	 * {@link TrustManager} instances trusting only this run's certificate.
	 */
	private TrustManager[] trustManagers = null;


	/**
	 * {@link AwsCredentialsProvider} for this run's credentials.
	 */
	private AwsCredentialsProvider credentialsProvider = null;

	/**
	 * Changes to resources before deploying, such as raising capacity.
	 */
	private final List<Map.Entry<String, Consumer<Map<String, Object>>>> adjustments = new ArrayList<>();

	/**
	 * {@link AwsDeployment} while started.
	 */
	private AwsDeployment deployment = null;

	/**
	 * Name the stacks are named from, once the first is deployed.
	 */
	private String stackBaseName = null;

	/**
	 * Names of the stacks deployed, by key, in the order created.
	 */
	private final Map<String, String> stackNames = new LinkedHashMap<>();

	/**
	 * Outputs of the stacks deployed, by stack key.
	 */
	private final Map<String, Map<String, String>> stackOutputs = new HashMap<>();

	/**
	 * Resources created through the API in place of CloudFormation, by logical
	 * id, with what each gave, to remove afterwards.
	 */
	private final Map<String, Map.Entry<EmulatorStandIn, Map<String, String>>> standIns = new LinkedHashMap<>();

	/**
	 * Secrets provided by the tests, by name.
	 */
	private final Map<String, String> providedSecrets = new HashMap<>();

	/**
	 * Parameter Store names of the secrets written, to remove afterwards.
	 */
	private final List<String> writtenSecrets = new ArrayList<>();

	/**
	 * Provides the value of a secret the tests' applications declare as provided,
	 * such as an app secret issued by Google. On AWS it comes from the
	 * developer's local secrets file.
	 *
	 * @param name  Name, under the secrets path.
	 * @param value Value.
	 * @return <code>this</code>.
	 */
	public AbstractAwsEmulatorConnectJunit provideSecret(String name, String value) {
		this.providedSecrets.put(name, value);
		return this;
	}

	/**
	 * <p>
	 * Changes the properties of every resource of a type before it is deployed to
	 * the emulator.
	 * <p>
	 * For example, a test making many requests quickly can raise a table's
	 * capacity, as a new table has no unused capacity saved up for bursts.
	 *
	 * @param type   Resource type, such as <code>AWS::DynamoDB::Table</code>.
	 * @param change Changes the properties.
	 * @return <code>this</code>.
	 */
	public AbstractAwsEmulatorConnectJunit adjust(String type, Consumer<Map<String, Object>> change) {
		this.adjustments.add(Map.entry(type, change));
		return this;
	}

	/**
	 * Obtains the {@link AwsDeployment} the tests compile their applications for.
	 *
	 * @return {@link AwsDeployment}.
	 */
	public AwsDeployment getDeployment() {
		this.ensureStarted();
		return this.deployment;
	}

	/**
	 * Instantiate with default {@link Configuration}.
	 */
	public AbstractAwsEmulatorConnectJunit() {
		this(new Configuration());
	}

	/**
	 * Instantiate.
	 *
	 * @param configuration {@link Configuration}.
	 */
	public AbstractAwsEmulatorConnectJunit(Configuration configuration) {
		this.configuration = configuration;
	}

	/**
	 * Obtains the port.
	 *
	 * @return Port.
	 */
	public int getPort() {
		return this.configuration.port;
	}

	/**
	 * Obtains the first port for resource endpoints, such as a DSQL cluster.
	 * 
	 * @return First port for resource endpoints.
	 */
	public int getFirstListenerPort() {
		return this.configuration.port + 1;
	}

	/**
	 * Obtains the last port for resource endpoints.
	 * 
	 * @return Last port for resource endpoints.
	 */
	public int getLastListenerPort() {
		return this.configuration.port + this.configuration.listenerPortCount;
	}

	/**
	 * Obtains the endpoint of the emulator.
	 *
	 * @return Endpoint of the emulator.
	 */
	public URI getEndpoint() {
		return URI.create("https://127.0.0.1:" + this.configuration.port);
	}

	/**
	 * Obtains the {@link Region}.
	 *
	 * @return {@link Region}.
	 */
	public Region getRegion() {
		return REGION;
	}

	/**
	 * Obtains the {@link AwsCredentialsProvider} for this run.
	 *
	 * @return {@link AwsCredentialsProvider}.
	 */
	public AwsCredentialsProvider getCredentialsProvider() {
		this.ensureStarted();
		return this.credentialsProvider;
	}

	/**
	 * Obtains the {@link TrustManager} instances that trust only this run's
	 * certificate.
	 *
	 * @return {@link TrustManager} instances.
	 */
	public TrustManager[] getTrustManagers() {
		this.ensureStarted();
		return this.trustManagers.clone();
	}

	/**
	 * <p>
	 * Configures the AWS SDK client builder to use the emulator, then builds the
	 * client.
	 * <p>
	 * For example:
	 *
	 * <pre>
	 * StsClient sts = emulator.client(StsClient.builder());
	 * </pre>
	 *
	 * @param <B>     Client builder type.
	 * @param <C>     Client type.
	 * @param builder AWS SDK client builder.
	 * @return Client connected to the emulator.
	 */
	public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> C client(B builder) {
		return this.configure(builder).build();
	}

	/**
	 * Configures the AWS SDK client builder to use the emulator. Allows further
	 * configuration before building.
	 *
	 * @param <B>     Client builder type.
	 * @param <C>     Client type.
	 * @param builder AWS SDK client builder.
	 * @return Configured builder.
	 */
	public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
		TrustManager[] trust = this.getTrustManagers();
		builder.endpointOverride(this.getEndpoint());
		builder.region(this.getRegion());
		builder.credentialsProvider(this.getCredentialsProvider());
		builder.httpClientBuilder(UrlConnectionHttpClient.builder().tlsTrustManagersProvider(() -> trust));
		builder.overrideConfiguration(
				(override) -> override.putAdvancedOption(SdkAdvancedClientOption.DISABLE_HOST_PREFIX_INJECTION, true));
		return builder;
	}

	/**
	 * Starts the emulator, or connects to it if already running.
	 *
	 * @throws Exception If fails to start.
	 */
	protected void startAwsEmulator() throws Exception {

		// Avoid starting if skipped
		if (isSkipAwsEmulator()) {
			System.out.println("AWS Emulator not available. Set " + AVAILABLE_ENVIRONMENT_VARIABLE
					+ " to other than false to use it.");
			return;
		}

		// Extend the start (such as starting Docker)
		this.extendStart();

		// Wait for the emulator to be ready
		this.waitUntilReady();

		// Applications compiled by the tests deploy their template to the emulator
		AbstractAwsEmulatorConnectJunit emulator = this;
		this.deployment = new AwsDeployment(new AwsDeployment.ClientConfigurer() {
			@Override
			public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
				return emulator.configure(builder);
			}
		}, (template) -> this.deployTemplate(template), this.getEndpoint());
		AwsDeployment.setCurrent(this.deployment);
	}

	/**
	 * Deploys the template through the emulator's CloudFormation.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @throws Exception If fails to deploy.
	 */
	private void deployTemplate(CloudFormationTemplate described) throws Exception {

		// Adjust a copy, so what the modules described is unchanged
		CloudFormationTemplate template = described.copy();
		template.complete();
		AfterDeploymentContext context = this.afterDeploymentContext(template);

		// Each stack, after the stacks it takes outputs from. The emulator has one
		// Region, so stacks of us-east-1 are in the same emulator.
		for (CloudFormationTemplate stack : template.getDeploymentOrder()) {
			for (Map.Entry<String, Consumer<Map<String, Object>>> adjustment : this.adjustments) {
				stack.adjust(adjustment.getKey(), adjustment.getValue());
			}

			// Resources the emulator's CloudFormation does not yet support, through the API
			Map<String, EmulatorStandIn> standInTypes = stack.getEmulatorStandIns();
			for (Map.Entry<String, CloudFormationTemplate.Resource> resource : new LinkedHashMap<>(
					stack.getResources()).entrySet()) {
				EmulatorStandIn standIn = standInTypes.get(resource.getValue().getType());
				if (standIn == null) {
					continue;
				}
				String standInKey = stack.getStackKey() + "/" + resource.getKey();
				Map.Entry<EmulatorStandIn, Map<String, String>> created = this.standIns.get(standInKey);
				if (created == null) {
					created = Map.entry(standIn, standIn.create(resource.getValue().getProperties(), context));
					this.standIns.put(standInKey, created);
				}
				stack.replaceResource(resource.getKey(), created.getValue());
			}

			// Resources, through CloudFormation
			if (!stack.getResources().isEmpty()) {
				this.deployStack(stack);
			}
		}

		// Settings the application's stack produces
		this.readSettings(template);

		// Secrets, which CloudFormation cannot create
		this.writeSecrets(template);

		// Work the modules need done once the stack exists
		for (AfterDeploymentWork work : template.getAfterDeployments().values()) {
			work.run(context);
		}
	}

	/**
	 * Records the settings the stack produced, from its outputs.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 */
	private void readSettings(CloudFormationTemplate template) {
		if (template.getSettings().isEmpty()) {
			return;
		}

		// Settings already known, such as from a resource created through the API
		Map<String, String> outputs = new HashMap<>();
		for (Map.Entry<String, Object> setting : template.getSettings().entrySet()) {
			if (setting.getValue() instanceof String) {
				outputs.put(CloudFormationTemplate.settingOutput(setting.getKey()), (String) setting.getValue());
			}
		}
		outputs.putAll(this.stackOutputs.getOrDefault(CloudFormationTemplate.MAIN_STACK, Map.of()));
		for (String name : template.getSettings().keySet()) {
			String value = outputs.get(CloudFormationTemplate.settingOutput(name));
			if (value == null) {
				throw new IllegalStateException("Stack gave no value for setting " + name);
			}
			this.deployment.putSetting(name, value);
		}
	}

	/**
	 * Creates the {@link AfterDeploymentContext}.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @return {@link AfterDeploymentContext}.
	 */
	private AfterDeploymentContext afterDeploymentContext(CloudFormationTemplate template) {
		AbstractAwsEmulatorConnectJunit emulator = this;
		return new AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				return emulator.deployment.getSetting(name);
			}

			@Override
			public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
				return emulator.configure(builder);
			}

			@Override
			public Optional<URI> getEndpoint() {
				return Optional.of(emulator.getEndpoint());
			}

			@Override
			public String readSecret(String name) {
				try (SsmClient ssm = emulator.client(SsmClient.builder())) {
					return ssm.getParameter((request) -> request.name(parameterName(template, name)).withDecryption(true))
							.parameter().value();
				}
			}

			@Override
			public void writeSecret(String name, String value) {
				String parameterName = parameterName(template, name);
				try (SsmClient ssm = emulator.client(SsmClient.builder())) {
					ssm.putParameter((request) -> request.name(parameterName).type(ParameterType.SECURE_STRING)
							.value(value).overwrite(true));
				}
				if (!emulator.writtenSecrets.contains(parameterName)) {
					emulator.writtenSecrets.add(parameterName);
				}
			}
		};
	}

	/**
	 * Obtains the Parameter Store name of a secret.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param name     Name of the secret.
	 * @return Parameter Store name.
	 */
	private static String parameterName(CloudFormationTemplate template, String name) {
		String path = template.getSecretsPath();
		if (path == null) {
			throw new IllegalStateException("Secret " + name + " is used, but no secrets module gives the path");
		}
		return path.endsWith("/") ? path + name : path + "/" + name;
	}

	/**
	 * Writes the secrets the template declares to Parameter Store, as a
	 * deployment does after the stack.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 */
	private void writeSecrets(CloudFormationTemplate template) {
		if (template.getSecrets().isEmpty()) {
			return;
		}
		String path = template.getSecretsPath();
		if (path == null) {
			throw new IllegalStateException("Secrets are declared, but no secrets module gives their path");
		}
		try (SsmClient ssm = this.client(SsmClient.builder())) {
			for (CloudFormationTemplate.SecretRequirement secret : template.getSecrets()) {
				String parameterName = path.endsWith("/") ? path + secret.getName() : path + "/" + secret.getName();
				String value;
				switch (secret.getSource()) {
				case GENERATED_KEY:
					byte[] key = new byte[32];
					RANDOM.nextBytes(key);
					value = Base64.getEncoder().encodeToString(key);
					break;
				case PROVIDED:
					value = this.providedSecrets.get(secret.getName());
					break;
				case AFTER_DEPLOYMENT:
					continue; // written by the work after deployment
				default:
					throw new IllegalStateException("Unknown secret source " + secret.getSource());
				}
				try {
					ssm.getParameter((request) -> request.name(parameterName));
					continue; // already there, so kept
				} catch (ParameterNotFoundException ex) {
					// Not yet written
				}
				if (value == null) {
					throw new IllegalStateException("Secret " + secret.getName() + " (" + secret.getDescription()
							+ ") must be provided. In tests, use provideSecret.");
				}
				String secretValue = value;
				ssm.putParameter((request) -> request.name(parameterName).type(ParameterType.SECURE_STRING)
						.value(secretValue).overwrite(false));
				this.writtenSecrets.add(parameterName);
			}
		}
	}

	/**
	 * Removes the resources created through the API in place of CloudFormation.
	 */
	private void deleteStandIns() {
		if (this.standIns.isEmpty()) {
			return;
		}
		AfterDeploymentContext context = this.afterDeploymentContext(new CloudFormationTemplate());
		for (Map.Entry<String, Map.Entry<EmulatorStandIn, Map<String, String>>> created : this.standIns.entrySet()) {
			try {
				created.getValue().getKey().delete(created.getValue().getValue(), context);
			} catch (Exception ex) {
				System.out.println("Failed to delete " + created.getKey() + ": " + ex.getMessage());
			}
		}
		this.standIns.clear();
	}

	/**
	 * Removes the secrets written for the tests.
	 */
	private void deleteSecrets() {
		if (this.writtenSecrets.isEmpty()) {
			return;
		}
		try (SsmClient ssm = this.client(SsmClient.builder())) {
			for (String parameterName : this.writtenSecrets) {
				try {
					ssm.deleteParameter((request) -> request.name(parameterName));
				} catch (ParameterNotFoundException ex) {
					// Already removed
				}
			}
		} catch (Exception ex) {
			System.out.println("Failed to delete secrets: " + ex.getMessage());
		} finally {
			this.writtenSecrets.clear();
		}
	}

	/**
	 * Deploys the template's resources as a stack.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @throws Exception If fails to deploy.
	 */
	private void deployStack(CloudFormationTemplate template) throws Exception {
		String body = template.toJson();

		// Outputs of the stacks deployed before, and the rest, such as where code is
		// uploaded, which the emulator does not use
		Map<String, String> inputs = new HashMap<>();
		for (CloudFormationTemplate.StackInput input : template.getInputs()) {
			String value = this.stackOutputs.getOrDefault(input.getStack(), Map.of()).get(input.getOutput());
			if (value == null) {
				throw new IllegalStateException(
						"Stack " + input.getStack() + " gave no output " + input.getOutput() + " for " + template.getStackKey());
			}
			inputs.put(input.getParameter(), value);
		}
		List<software.amazon.awssdk.services.cloudformation.model.Parameter> parameters = new java.util.ArrayList<>();
		for (String name : template.getParameters().keySet()) {
			if (!inputs.containsKey(name) && template.getParameterDefaults().containsKey(name)) {
				continue; // its default, as before the deployer gives it
			}
			parameters.add(software.amazon.awssdk.services.cloudformation.model.Parameter.builder().parameterKey(name)
					.parameterValue(inputs.getOrDefault(name, "officecloud-emulator")).build());
		}

		try (CloudFormationClient cloudFormation = this.client(CloudFormationClient.builder())) {
			if (this.stackBaseName == null) {
				this.stackBaseName = "officecloud-test-" + Long.toHexString(System.nanoTime());
			}
			String key = template.getStackKey();
			String existing = this.stackNames.get(key);
			String name = (existing != null) ? existing
					: CloudFormationTemplate.MAIN_STACK.equals(key) ? this.stackBaseName
							: this.stackBaseName + "-" + key.toLowerCase(java.util.Locale.ROOT);
			boolean isChanged = true;
			if (existing == null) {
				cloudFormation.createStack((request) -> request.stackName(name).templateBody(body).parameters(parameters)
						.capabilities(Capability.CAPABILITY_IAM, Capability.CAPABILITY_NAMED_IAM));
				this.stackNames.put(key, name);
			} else {
				try {
					cloudFormation.updateStack((request) -> request.stackName(name).templateBody(body).parameters(parameters)
							.capabilities(Capability.CAPABILITY_IAM, Capability.CAPABILITY_NAMED_IAM));
				} catch (CloudFormationException ex) {
					if (!String.valueOf(ex.getMessage()).contains("No updates")) {
						throw ex;
					}
					isChanged = false; // already deployed
				}
			}
			if (isChanged) {
				awaitStack(cloudFormation, name, true);
			}

			// Outputs, for the stacks deployed after and the settings
			Map<String, String> outputs = new HashMap<>();
			for (Output output : cloudFormation.describeStacks((request) -> request.stackName(name)).stacks().get(0)
					.outputs()) {
				outputs.put(output.outputKey(), output.outputValue());
			}
			this.stackOutputs.put(key, outputs);
		}
	}

	/**
	 * Waits for the stack to finish changing.
	 *
	 * @param cloudFormation {@link CloudFormationClient}.
	 * @param stackName      Name of the stack.
	 * @param isDeploying    Whether deploying, so a failure is reported.
	 * @throws Exception If the stack fails or takes too long.
	 */
	private static void awaitStack(CloudFormationClient cloudFormation, String stackName, boolean isDeploying)
			throws Exception {
		long end = System.currentTimeMillis() + 120_000;
		while (System.currentTimeMillis() < end) {
			Stack stack;
			try {
				stack = cloudFormation.describeStacks((request) -> request.stackName(stackName)).stacks().get(0);
			} catch (CloudFormationException ex) {
				if (!isDeploying) {
					return; // deleted
				}
				throw ex;
			}
			String status = stack.stackStatusAsString();
			if (!status.endsWith("_IN_PROGRESS")) {
				if (isDeploying && !(status.equals("CREATE_COMPLETE") || status.equals("UPDATE_COMPLETE"))) {
					StringBuilder reasons = new StringBuilder();
					for (StackEvent event : cloudFormation.describeStackEvents((request) -> request.stackName(stackName))
							.stackEvents()) {
						if (event.resourceStatusAsString().endsWith("_FAILED")) {
							reasons.append("\n  ").append(event.logicalResourceId()).append(": ")
									.append(event.resourceStatusReason());
						}
					}
					throw new IllegalStateException("Stack " + stackName + " " + status + reasons);
				}
				return;
			}
			Thread.sleep(100);
		}
		throw new IllegalStateException("Stack " + stackName + " did not finish in time");
	}

	/**
	 * Deletes the deployed stack, removing what the tests' applications asked for.
	 */
	private void deleteStack() {
		if (this.stackNames.isEmpty()) {
			return;
		}

		// Last created first, as each may use what the ones before it created
		List<String> names = new ArrayList<>(this.stackNames.values());
		java.util.Collections.reverse(names);
		this.stackNames.clear();
		this.stackOutputs.clear();
		this.stackBaseName = null;
		try (CloudFormationClient cloudFormation = this.client(CloudFormationClient.builder())) {
			for (String name : names) {
				try {
					cloudFormation.deleteStack((request) -> request.stackName(name));
					awaitStack(cloudFormation, name, false);
				} catch (Exception ex) {
					System.out.println("Failed to delete stack " + name + ": " + ex.getMessage());
				}
			}
		}
	}

	/**
	 * Allows overriding to extend starting.
	 *
	 * @throws Exception Possible start failure.
	 */
	protected void extendStart() throws Exception {
		// Does nothing by default
	}

	/**
	 * Stops the emulator.
	 *
	 * @throws Exception If fails to stop.
	 */
	protected void stopAwsEmulator() throws Exception {

		// Avoid stopping if skipped
		if (isSkipAwsEmulator()) {
			return;
		}

		try {
			// Remove what was deployed
			if (this.trustManagers != null) {
				this.deleteStack();
				this.deleteStandIns();
				this.deleteSecrets();
			}
		} finally {
			AwsDeployment.setCurrent(null);
			this.deployment = null;
		}
		try {
			// Clear this run's details
			this.trustManagers = null;
			this.credentialsProvider = null;

		} finally {
			// Extend the stop
			this.extendStop();
		}
	}

	/**
	 * Allows overriding to extend stopping.
	 *
	 * @throws Exception Possible stop failure.
	 */
	protected void extendStop() throws Exception {
		// Does nothing by default
	}

	/**
	 * Ensures the emulator is started.
	 */
	private void ensureStarted() {
		if (this.trustManagers == null) {
			throw new IllegalStateException(isSkipAwsEmulator()
					? "AWS Emulator skipped, as " + AVAILABLE_ENVIRONMENT_VARIABLE + " is false"
					: "AWS Emulator not started. Register the extension with @RegisterExtension");
		}
	}

	/**
	 * Waits for the emulator to be ready, then loads this run's certificate and
	 * credentials.
	 *
	 * @throws Exception If fails to connect in time.
	 */
	protected void waitUntilReady() throws Exception {
		Path directory = getEmulatorDirectory(this.configuration.port);
		Path caFile = directory.resolve(CA_FILE_NAME);
		Path credentialsFile = directory.resolve(CREDENTIALS_FILE_NAME);
		URI health = this.getEndpoint().resolve("/__admin/health");

		// Try until ready or timed out (files are rewritten on each start)
		long endTime = System.currentTimeMillis() + (this.configuration.startTimeout * 1000L);
		Exception lastFailure = null;
		while (System.currentTimeMillis() < endTime) {
			try {
				if (Files.isRegularFile(caFile) && Files.isRegularFile(credentialsFile)) {

					// Trust only this run's certificate
					TrustManager[] trust = loadTrustManagers(caFile);

					// Check the emulator is healthy
					SSLContext ssl = SSLContext.getInstance("TLS");
					ssl.init(null, trust, null);
					HttpClient http = HttpClient.newBuilder().sslContext(ssl).connectTimeout(Duration.ofSeconds(5))
							.build();
					HttpResponse<String> response = http.send(
							HttpRequest.newBuilder(health).timeout(Duration.ofSeconds(5)).GET().build(),
							HttpResponse.BodyHandlers.ofString());
					if ((response.statusCode() == 200) && ("ok".equals(response.body().trim()))) {

						// Ready, so load this run's credentials
						this.credentialsProvider = loadCredentials(credentialsFile);
						this.trustManagers = trust;
						return;
					}
					lastFailure = new IllegalStateException("AWS Emulator health check returned status "
							+ response.statusCode());
				}
			} catch (Exception ex) {
				lastFailure = ex; // not ready yet
			}

			// Try again shortly
			Thread.sleep(200);
		}

		// Timed out
		throw new IllegalStateException("AWS Emulator not ready on port " + this.configuration.port + " within "
				+ this.configuration.startTimeout + " seconds", lastFailure);
	}

	/**
	 * Loads {@link TrustManager} instances trusting only the certificates in the
	 * file.
	 *
	 * @param caFile PEM certificate file.
	 * @return {@link TrustManager} instances.
	 * @throws Exception If fails to load the certificates.
	 */
	private static TrustManager[] loadTrustManagers(Path caFile) throws Exception {
		KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
		keyStore.load(null, null);
		Collection<? extends Certificate> certificates;
		try (InputStream input = Files.newInputStream(caFile)) {
			certificates = CertificateFactory.getInstance("X.509").generateCertificates(input);
		}
		if (certificates.isEmpty()) {
			throw new IllegalStateException("No certificate in " + caFile);
		}
		int index = 0;
		for (Certificate certificate : certificates) {
			keyStore.setCertificateEntry("aws-emulator-" + (index++), certificate);
		}
		TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
		factory.init(keyStore);
		return factory.getTrustManagers();
	}

	/**
	 * Loads this run's credentials. The values are never logged.
	 *
	 * @param credentialsFile Credentials file written by the emulator.
	 * @return {@link AwsCredentialsProvider}.
	 */
	private static AwsCredentialsProvider loadCredentials(Path credentialsFile) {
		ProfileFile profiles = ProfileFile.builder().content(credentialsFile).type(ProfileFile.Type.CREDENTIALS)
				.build();
		Map<String, Profile> all = profiles.profiles();
		Profile profile = all.containsKey("default") ? all.get("default")
				: all.values().stream().findFirst().orElseThrow(
						() -> new IllegalStateException("No profile in AWS Emulator credentials file"));
		String accessKey = profile.property(ProfileProperty.AWS_ACCESS_KEY_ID).orElseThrow(
				() -> new IllegalStateException("No access key in AWS Emulator credentials file"));
		String secretKey = profile.property(ProfileProperty.AWS_SECRET_ACCESS_KEY).orElseThrow(
				() -> new IllegalStateException("No secret key in AWS Emulator credentials file"));
		return StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
	}

}
