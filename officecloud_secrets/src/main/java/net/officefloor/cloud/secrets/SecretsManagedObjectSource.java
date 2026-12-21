package net.officefloor.cloud.secrets;

import java.util.List;
import java.util.function.Supplier;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;

import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.ManagedObjectExecuteContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectService;
import net.officefloor.frame.api.managedobject.source.ManagedObjectServiceContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import software.amazon.awssdk.services.ssm.SsmClient;

/**
 * <p>
 * {@link ManagedObjectSource} providing {@link Secrets}.
 * <p>
 * Secrets are read from Parameter Store secure strings, named
 * <code>&lt;path&gt;&lt;secret name&gt;</code>.
 *
 * @author Daniel Sagenschneider
 */
public class SecretsManagedObjectSource extends AbstractManagedObjectSource<None, None> implements ManagedObject {

	/**
	 * Property for the Parameter Store path that all secrets are under.
	 */
	public static final String PROPERTY_PATH = "path";

	/**
	 * Default Parameter Store path.
	 */
	public static final String DEFAULT_PATH = "/officecloud/" + CloudFormationTemplate.APPLICATION_TOKEN + "/";

	/**
	 * Path that all secrets are under.
	 */
	private String path;

	/**
	 * Factory for the {@link SsmClient}. Captured on loading, as the start may be
	 * on another thread.
	 */
	private Supplier<SsmClient> ssmFactory;

	/**
	 * Path given, such as by tests, or <code>null</code>.
	 */
	private String givenPath;

	/**
	 * {@link SsmClient}.
	 */
	private SsmClient ssm;

	/**
	 * {@link Secrets}.
	 */
	private Secrets secrets;

	/**
	 * {@link AwsDeployment} compiled for, so declared secrets are written before
	 * starting. <code>null</code> if none.
	 */
	private AwsDeployment deployment;

	/**
	 * Creates the ARN, for <code>Fn::Sub</code>, of every parameter under a path.
	 * Secure strings use the AWS managed key, which needs no permission of its
	 * own.
	 *
	 * @param path Path, ending with <code>/</code>.
	 * @return ARN of every parameter under the path.
	 */
	public static String parameterArn(String path) {
		String prefix = path.startsWith("/") ? path : "/" + path;
		return "arn:${AWS::Partition}:ssm:${AWS::Region}:${AWS::AccountId}:parameter" + prefix + "*";
	}

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		this.path = context.getManagedObjectSourceContext().getProperty(PROPERTY_PATH, DEFAULT_PATH);
		this.ssmFactory = SecretsConnect.getSsmClientFactory();
		this.givenPath = SecretsConnect.getPath();
		context.setObjectClass(Secrets.class);

		// Describe the access for the deployment (no side effects). CloudFormation
		// cannot create secure strings, so each module declares the secrets it
		// needs, and they are written after the stack.
		this.deployment = AwsDeployment.getCurrent().orElse(null);
		if (this.deployment != null) {
			CloudFormationTemplate template = this.deployment.getTemplate();
			template.secretsPath(this.path);
			// The application's own path, its name being its main stack's
			String stacked = CloudFormationTemplate.secretsPath(this.path, "${AWS::StackName}");
			template.allow(List.of("ssm:GetParameter"), CloudFormationTemplate.sub(parameterArn(stacked)));
			if (CloudFormationTemplate.isApplicationSecretsPath(this.path)) {
				template.setting(CloudFormationTemplate.SECRETS_PATH_SETTING, CloudFormationTemplate.sub(stacked));
			}
		}
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Ensure the declared secrets exist, such as in AWS Emulator
		if (this.deployment != null) {
			this.deployment.ensureDeployed();
		}

		// The application's own path, as its stack gives it
		if (this.givenPath != null) {
			this.path = this.givenPath;
		} else if (CloudFormationTemplate.isApplicationSecretsPath(this.path)) {
			this.path = (this.deployment != null)
					? this.deployment.getSetting(CloudFormationTemplate.SECRETS_PATH_SETTING)
					: AwsDeployment.environmentSetting(CloudFormationTemplate.SECRETS_PATH_SETTING);
		}

		context.addService(new ManagedObjectService<None>() {

			@Override
			public void startServicing(ManagedObjectServiceContext<None> serviceContext) throws Exception {
				SecretsManagedObjectSource source = SecretsManagedObjectSource.this;
				source.ssm = source.ssmFactory.get();
				source.secrets = new ParameterStoreSecrets(source.ssm, source.path);
			}

			@Override
			public void stopServicing() {
				SecretsManagedObjectSource source = SecretsManagedObjectSource.this;
				if (source.ssm != null) {
					source.ssm.close();
				}
				source.ssm = null;
				source.secrets = null;
			}
		});
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return this;
	}

	/*
	 * ======================= ManagedObject ===========================
	 */

	@Override
	public Object getObject() throws Throwable {
		return this.secrets;
	}

}
