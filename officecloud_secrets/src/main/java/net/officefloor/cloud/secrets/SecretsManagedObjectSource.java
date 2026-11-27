package net.officefloor.cloud.secrets;

import java.util.function.Supplier;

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
	public static final String DEFAULT_PATH = "/officecloud/";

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
	 * {@link SsmClient}.
	 */
	private SsmClient ssm;

	/**
	 * {@link Secrets}.
	 */
	private Secrets secrets;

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
		context.setObjectClass(Secrets.class);
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {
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
