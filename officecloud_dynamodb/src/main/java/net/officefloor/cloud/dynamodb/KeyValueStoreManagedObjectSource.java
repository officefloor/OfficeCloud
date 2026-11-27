package net.officefloor.cloud.dynamodb;

import java.time.Clock;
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
 * {@link ManagedObjectSource} providing a {@link KeyValueStore} kept in a
 * DynamoDB table.
 * <p>
 * Add one per table. The table is created by
 * {@link DynamoDbKeyValueStore#createTable(DynamoDbClient, String, long, long)}
 * locally, and by the deployment on AWS.
 *
 * @author Daniel Sagenschneider
 */
public class KeyValueStoreManagedObjectSource extends AbstractManagedObjectSource<None, None>
		implements ManagedObject {

	/**
	 * Property for the name of the DynamoDB table.
	 */
	public static final String PROPERTY_TABLE = "table";

	/**
	 * Name of the table.
	 */
	private String tableName;

	/**
	 * Factory for the {@link DynamoDbClient}. Captured on loading, as the start
	 * may be on another thread.
	 */
	private Supplier<DynamoDbClient> clientFactory;

	/**
	 * {@link DynamoDbClient}.
	 */
	private DynamoDbClient client;

	/**
	 * {@link KeyValueStore}.
	 */
	private KeyValueStore store;

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		context.addProperty(PROPERTY_TABLE, "DynamoDB table");
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		this.tableName = context.getManagedObjectSourceContext().getProperty(PROPERTY_TABLE);
		this.clientFactory = DynamoDbConnect.getDynamoDbClientFactory();
		context.setObjectClass(KeyValueStore.class);
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {
		context.addService(new ManagedObjectService<None>() {

			@Override
			public void startServicing(ManagedObjectServiceContext<None> serviceContext) throws Exception {
				KeyValueStoreManagedObjectSource source = KeyValueStoreManagedObjectSource.this;
				source.client = source.clientFactory.get();
				source.store = new DynamoDbKeyValueStore(source.client, source.tableName, Clock.systemUTC());
			}

			@Override
			public void stopServicing() {
				KeyValueStoreManagedObjectSource source = KeyValueStoreManagedObjectSource.this;
				if (source.client != null) {
					source.client.close();
				}
				source.client = null;
				source.store = null;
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
		return this.store;
	}

}
