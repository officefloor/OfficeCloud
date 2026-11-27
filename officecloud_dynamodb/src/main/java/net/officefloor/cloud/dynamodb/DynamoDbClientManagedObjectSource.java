package net.officefloor.cloud.dynamodb;

import java.util.function.Supplier;

import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.ManagedObjectExecuteContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectService;
import net.officefloor.frame.api.managedobject.source.ManagedObjectServiceContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * <p>
 * {@link ManagedObjectSource} providing the AWS SDK {@link DynamoDbClient}, for
 * work the generic {@link KeyValueStore} does not cover.
 * <p>
 * Code using it depends on DynamoDB directly. Prefer the {@link KeyValueStore}
 * where it is enough.
 *
 * @author Daniel Sagenschneider
 */
public class DynamoDbClientManagedObjectSource extends AbstractManagedObjectSource<None, None>
		implements ManagedObject {

	/**
	 * Factory for the {@link DynamoDbClient}. Captured on loading, as the start
	 * may be on another thread.
	 */
	private Supplier<DynamoDbClient> clientFactory;

	/**
	 * {@link DynamoDbClient}.
	 */
	private DynamoDbClient client;

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		this.clientFactory = DynamoDbConnect.getDynamoDbClientFactory();
		context.setObjectClass(DynamoDbClient.class);
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {
		context.addService(new ManagedObjectService<None>() {

			@Override
			public void startServicing(ManagedObjectServiceContext<None> serviceContext) throws Exception {
				DynamoDbClientManagedObjectSource source = DynamoDbClientManagedObjectSource.this;
				source.client = source.clientFactory.get();
			}

			@Override
			public void stopServicing() {
				DynamoDbClientManagedObjectSource source = DynamoDbClientManagedObjectSource.this;
				if (source.client != null) {
					source.client.close();
				}
				source.client = null;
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
		return this.client;
	}

}
