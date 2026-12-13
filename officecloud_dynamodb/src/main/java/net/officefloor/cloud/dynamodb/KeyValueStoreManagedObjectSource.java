package net.officefloor.cloud.dynamodb;

import java.time.Clock;
import java.util.function.Supplier;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.ManagedObjectExecuteContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectService;
import net.officefloor.frame.api.managedobject.source.ManagedObjectServiceContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSourceContext;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * <p>
 * {@link ManagedObjectSource} providing a {@link KeyValueStore} kept in a
 * DynamoDB table.
 * <p>
 * Add one per table. The table is made by the deployment, named after the
 * stack, on AWS and AWS Emulator alike, and its full name read from
 * {@link DynamoDbKeyValueStore#tableSetting(String)}. Without a deployment or
 * the setting, such as a table made by
 * {@link DynamoDbKeyValueStore#createTable(DynamoDbClient, String, long, long)}
 * in a test, the table is named as given.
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
	 * Property for the table's read capacity units. Defaults to
	 * {@link DynamoDbKeyValueStore#DEFAULT_CAPACITY_UNITS}, inside the Always Free
	 * allowance.
	 */
	public static final String PROPERTY_READ_CAPACITY = "read.capacity";

	/**
	 * Property for the table's write capacity units. Defaults to
	 * {@link DynamoDbKeyValueStore#DEFAULT_CAPACITY_UNITS}.
	 */
	public static final String PROPERTY_WRITE_CAPACITY = "write.capacity";

	/**
	 * {@link AwsDeployment} compiled for, so its template is deployed before
	 * starting. <code>null</code> if none.
	 */
	private AwsDeployment deployment;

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
		ManagedObjectSourceContext<None> mosContext = context.getManagedObjectSourceContext();
		this.tableName = mosContext.getProperty(PROPERTY_TABLE);
		long readCapacity = Long.parseLong(mosContext.getProperty(PROPERTY_READ_CAPACITY,
				String.valueOf(DynamoDbKeyValueStore.DEFAULT_CAPACITY_UNITS)));
		long writeCapacity = Long.parseLong(mosContext.getProperty(PROPERTY_WRITE_CAPACITY,
				String.valueOf(DynamoDbKeyValueStore.DEFAULT_CAPACITY_UNITS)));
		this.clientFactory = DynamoDbConnect.getDynamoDbClientFactory();
		context.setObjectClass(KeyValueStore.class);

		// Describe the table for the deployment (no side effects)
		this.deployment = AwsDeployment.getCurrent().orElse(null);
		if (this.deployment != null) {
			DynamoDbKeyValueStore.addTable(this.deployment.getTemplate(), this.tableName, readCapacity,
					writeCapacity);
		}
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Ensure what the compile described exists, such as in AWS Emulator, then
		// read the table's full name
		String table;
		if (this.deployment != null) {
			this.deployment.ensureDeployed();
			table = DynamoDbKeyValueStore.tableName(this.tableName, this.deployment.getSettings()::get);
		} else {
			table = DynamoDbKeyValueStore.tableName(this.tableName,
					(setting) -> System.getenv(AwsDeployment.environmentVariable(setting)));
		}

		context.addService(new ManagedObjectService<None>() {

			@Override
			public void startServicing(ManagedObjectServiceContext<None> serviceContext) throws Exception {
				KeyValueStoreManagedObjectSource source = KeyValueStoreManagedObjectSource.this;
				source.client = source.clientFactory.get();
				source.store = new DynamoDbKeyValueStore(source.client, table, Clock.systemUTC());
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
