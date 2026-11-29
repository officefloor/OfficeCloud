package net.officefloor.cloud.cloudformation;

import java.util.Map;
import java.util.Optional;

import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;

/**
 * <p>
 * The deployment OfficeFloor is compiling an application for: its
 * {@link CloudFormationTemplate}, how AWS SDK clients reach AWS, and how the
 * template is deployed before the application starts.
 * <p>
 * A deployment tool sets it to collect the template, and tests set it so the
 * template is deployed to AWS Emulator. When none is set, modules do nothing
 * extra and reach AWS as normal.
 * <p>
 * Modules use it in <code>loadMetaData</code>, which must have no side
 * effects: they only add to the template. They call {@link #ensureDeployed()}
 * when starting, so everything the compile added exists before it is used.
 *
 * @author Daniel Sagenschneider
 */
public class AwsDeployment {

	/**
	 * Configures AWS SDK clients, such as to reach AWS Emulator.
	 */
	@FunctionalInterface
	public static interface ClientConfigurer {

		/**
		 * Configures the builder.
		 *
		 * @param <B>     Builder type.
		 * @param <C>     Client type.
		 * @param builder Builder.
		 * @return The same builder.
		 */
		<B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder);
	}

	/**
	 * Deploys the template.
	 */
	@FunctionalInterface
	public static interface Deployer {

		/**
		 * Deploys the template, creating or updating its resources.
		 *
		 * @param template {@link CloudFormationTemplate}.
		 * @throws Exception If fails to deploy.
		 */
		void deploy(CloudFormationTemplate template) throws Exception;
	}

	/**
	 * OfficeFloor property naming the component being compiled, given by the
	 * build describing it, so modules can name what they create after it.
	 */
	public static final String PROPERTY_COMPONENT = "officecloud.component";

	/**
	 * Deployment for the current thread.
	 */
	private static final ThreadLocal<AwsDeployment> current = new ThreadLocal<>();

	/**
	 * Specifies the deployment for the current thread, which compiles the
	 * application.
	 *
	 * @param deployment {@link AwsDeployment}. <code>null</code> to clear.
	 */
	public static void setCurrent(AwsDeployment deployment) {
		if (deployment != null) {
			current.set(deployment);
		} else {
			current.remove();
		}
	}

	/**
	 * Obtains the deployment for the current thread.
	 *
	 * @return {@link AwsDeployment}, or empty if none.
	 */
	public static Optional<AwsDeployment> getCurrent() {
		return Optional.ofNullable(current.get());
	}

	private final CloudFormationTemplate template = new CloudFormationTemplate();

	private final ClientConfigurer clientConfigurer;

	private final Deployer deployer;

	private int deployedVersion = 0;

	private final java.net.URI endpoint;

	private final Map<String, String> settings = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * Obtains the environment variable a setting reaches the running application
	 * in, on AWS.
	 *
	 * @param name Name of the setting, such as
	 *             <code>officecloud.cognito.user.pool.id</code>.
	 * @return Environment variable, such as
	 *         <code>OFFICECLOUD_COGNITO_USER_POOL_ID</code>.
	 */
	public static String environmentVariable(String name) {
		return name.replaceAll("[^A-Za-z0-9]", "_").toUpperCase(java.util.Locale.ROOT);
	}

	/**
	 * Obtains a setting the stack produced, for a running application, from its
	 * environment variable.
	 *
	 * @param name Name of the setting.
	 * @return Value.
	 * @throws IllegalStateException If not set.
	 */
	public static String environmentSetting(String name) throws IllegalStateException {
		String value = System.getenv(environmentVariable(name));
		if ((value == null) || value.isBlank()) {
			throw new IllegalStateException(
					"Setting " + name + " not available. Expected environment variable " + environmentVariable(name));
		}
		return value;
	}

	/**
	 * Instantiate.
	 *
	 * @param clientConfigurer {@link ClientConfigurer}. <code>null</code> for AWS as
	 *                         normal.
	 * @param deployer         {@link Deployer}. <code>null</code> to only collect
	 *                         the template, such as for a deployment tool.
	 */
	public AwsDeployment(ClientConfigurer clientConfigurer, Deployer deployer) {
		this(clientConfigurer, deployer, null);
	}

	/**
	 * Instantiate.
	 *
	 * @param clientConfigurer {@link ClientConfigurer}. <code>null</code> for AWS as
	 *                         normal.
	 * @param deployer         {@link Deployer}. <code>null</code> to only collect
	 *                         the template.
	 * @param endpoint         Endpoint all AWS services are reached at, such as AWS
	 *                         Emulator. <code>null</code> for AWS as normal.
	 */
	public AwsDeployment(ClientConfigurer clientConfigurer, Deployer deployer, java.net.URI endpoint) {
		this.clientConfigurer = clientConfigurer;
		this.deployer = deployer;
		this.endpoint = endpoint;
	}

	/**
	 * Indicates whether only collecting what the modules describe, such as for a
	 * component's definition, so nothing will run.
	 *
	 * @return <code>true</code> if only collecting.
	 */
	public boolean isOnlyCollecting() {
		return this.deployer == null;
	}

	/**
	 * Obtains the endpoint all AWS services are reached at.
	 *
	 * @return Endpoint, or empty for AWS as normal.
	 */
	public Optional<java.net.URI> getEndpoint() {
		return Optional.ofNullable(this.endpoint);
	}

	/**
	 * Records a setting the deployed stack produced. Used by the {@link Deployer}.
	 *
	 * @param name  Name of the setting.
	 * @param value Value.
	 */
	public void putSetting(String name, String value) {
		this.settings.put(name, value);
	}

	/**
	 * Obtains a setting the stack produced. Call after {@link #ensureDeployed()}.
	 * Without one recorded, it is read from its environment variable, as on AWS.
	 *
	 * @param name Name of the setting.
	 * @return Value.
	 * @throws IllegalStateException If not available.
	 */
	public String getSetting(String name) throws IllegalStateException {
		String value = this.settings.get(name);
		return (value != null) ? value : environmentSetting(name);
	}

	/**
	 * Obtains the settings the stack produced, keyed by name, such as to pass to
	 * a function as environment variables. Call after {@link #ensureDeployed()}.
	 *
	 * @return Settings recorded so far.
	 */
	public Map<String, String> getSettings() {
		return Map.copyOf(this.settings);
	}

	/**
	 * Obtains the {@link CloudFormationTemplate} to add to.
	 *
	 * @return {@link CloudFormationTemplate}.
	 */
	public CloudFormationTemplate getTemplate() {
		return this.template;
	}

	/**
	 * Configures an AWS SDK client builder for this deployment.
	 *
	 * @param <B>     Builder type.
	 * @param <C>     Client type.
	 * @param builder Builder.
	 * @return The same builder.
	 */
	public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
		return (this.clientConfigurer == null) ? builder : this.clientConfigurer.configure(builder);
	}

	/**
	 * Ensures everything added to the template is deployed. Deploys again only
	 * when something has been added since.
	 *
	 * @throws Exception If fails to deploy.
	 */
	public synchronized void ensureDeployed() throws Exception {
		if (this.deployer == null) {
			return; // only collecting
		}
		int version = this.template.getVersion();
		if ((version == this.deployedVersion) || this.template.isEmpty()) {
			return; // up to date
		}
		this.deployer.deploy(this.template);
		this.deployedVersion = version;
	}

}
