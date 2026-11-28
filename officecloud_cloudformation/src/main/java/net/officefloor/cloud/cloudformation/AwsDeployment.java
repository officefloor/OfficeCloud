package net.officefloor.cloud.cloudformation;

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

	/**
	 * Instantiate.
	 *
	 * @param clientConfigurer {@link ClientConfigurer}. <code>null</code> for AWS as
	 *                         normal.
	 * @param deployer         {@link Deployer}. <code>null</code> to only collect
	 *                         the template, such as for a deployment tool.
	 */
	public AwsDeployment(ClientConfigurer clientConfigurer, Deployer deployer) {
		this.clientConfigurer = clientConfigurer;
		this.deployer = deployer;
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
