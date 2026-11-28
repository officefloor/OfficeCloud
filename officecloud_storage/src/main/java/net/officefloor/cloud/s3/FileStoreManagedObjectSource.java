package net.officefloor.cloud.s3;

import java.util.ArrayList;
import java.util.List;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.storage.FileStore;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.ManagedObjectExecuteContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectService;
import net.officefloor.frame.api.managedobject.source.ManagedObjectServiceContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSourceContext;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;

/**
 * {@link ManagedObjectSource} providing a {@link FileStore} in an S3 bucket the
 * application describes while compiling.
 *
 * @author Daniel Sagenschneider
 */
public class FileStoreManagedObjectSource extends AbstractManagedObjectSource<None, None> implements ManagedObject {

	/**
	 * Property for the logical name of the bucket. Applications naming the same
	 * bucket share it.
	 */
	public static final String PROPERTY_BUCKET = "bucket";

	/**
	 * Default logical name of the bucket.
	 */
	public static final String DEFAULT_BUCKET = "files";

	/**
	 * Property for the application's origins, separated by commas, so the
	 * browser may upload and download directly.
	 */
	public static final String PROPERTY_ORIGINS = "origins";

	private String bucket;

	private AwsDeployment deployment;

	private S3Connect.Connection connection;

	private FileStore store;

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		ManagedObjectSourceContext<None> mosContext = context.getManagedObjectSourceContext();
		this.bucket = mosContext.getProperty(PROPERTY_BUCKET, DEFAULT_BUCKET);
		List<String> origins = new ArrayList<>();
		for (String origin : mosContext.getProperty(PROPERTY_ORIGINS, "").split(",")) {
			String trimmed = origin.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://localhost")) {
				throw new IllegalArgumentException(PROPERTY_ORIGINS + " must be https addresses: " + trimmed);
			}
			origins.add(trimmed);
		}
		context.setObjectClass(FileStore.class);

		// Describe the bucket for the deployment (no side effects)
		this.deployment = AwsDeployment.getCurrent().orElse(null);
		if (this.deployment != null) {
			S3FileStoreDeployment.describe(this.deployment.getTemplate(), this.bucket, origins);
		}
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Ensure the bucket exists, then read its name
		String bucketName;
		if (this.deployment != null) {
			this.deployment.ensureDeployed();
			bucketName = this.deployment.getSetting(S3FileStoreDeployment.bucketSetting(this.bucket));
		} else {
			bucketName = AwsDeployment.environmentSetting(S3FileStoreDeployment.bucketSetting(this.bucket));
		}

		context.addService(new ManagedObjectService<None>() {

			@Override
			public void startServicing(ManagedObjectServiceContext<None> serviceContext) throws Exception {
				FileStoreManagedObjectSource source = FileStoreManagedObjectSource.this;
				source.connection = S3Connect.connect(source.deployment);
				source.store = new S3FileStore(source.connection.getClient(), source.connection.getPresigner(),
						bucketName);
			}

			@Override
			public void stopServicing() {
				FileStoreManagedObjectSource source = FileStoreManagedObjectSource.this;
				if (source.connection != null) {
					source.connection.close();
				}
				source.connection = null;
				source.store = null;
			}
		});
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return this;
	}

	@Override
	public Object getObject() throws Throwable {
		return this.store;
	}

}
