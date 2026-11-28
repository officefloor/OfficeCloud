package net.officefloor.cloud.dynamodb.test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.dynamodb.DynamoDbConnect;
import net.officefloor.cloud.dynamodb.DynamoDbKeyValueStore;
import net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException;

/**
 * <p>
 * {@link Extension} that creates DynamoDB tables in AWS Emulator, and points
 * the DynamoDB managed objects at the emulator.
 * <p>
 * Register after the emulator, so it starts first:
 *
 * <pre>
 * &#64;RegisterExtension
 * &#64;Order(1)
 * static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();
 *
 * &#64;RegisterExtension
 * &#64;Order(2)
 * static final DynamoDbExtension dynamo = new DynamoDbExtension(emulator).keyValueTable("sessions");
 * </pre>
 *
 * Tables created while loaded are deleted on unloading. Requires
 * <code>officecloud_awsemulator</code> as a test dependency.
 *
 * @author Daniel Sagenschneider
 */
public class DynamoDbExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

	/**
	 * AWS Emulator.
	 */
	private final AbstractAwsEmulatorConnectJunit emulator;

	/**
	 * Set up of the tables.
	 */
	private final List<Consumer<DynamoDbClient>> setups = new ArrayList<>();

	/**
	 * Tables existing before loading.
	 */
	private final Set<String> existingTables = new HashSet<>();

	/**
	 * {@link DynamoDbClient} while loaded.
	 */
	private DynamoDbClient client = null;

	/**
	 * Indicates if load for each test.
	 */
	private boolean isEach = true;

	/**
	 * Instantiate.
	 *
	 * @param emulator AWS Emulator.
	 */
	public DynamoDbExtension(AbstractAwsEmulatorConnectJunit emulator) {
		this.emulator = emulator;
	}

	/**
	 * Adds a table for a {@link KeyValueStoreManagedObjectSource}.
	 *
	 * @param tableName Name of the table. Must match the
	 *                  {@link KeyValueStoreManagedObjectSource#PROPERTY_TABLE}
	 *                  property.
	 * @return <code>this</code>.
	 */
	public DynamoDbExtension keyValueTable(String tableName) {
		return this.keyValueTable(tableName, DynamoDbKeyValueStore.DEFAULT_CAPACITY_UNITS,
				DynamoDbKeyValueStore.DEFAULT_CAPACITY_UNITS);
	}

	/**
	 * <p>
	 * Adds a table for a {@link KeyValueStoreManagedObjectSource}, with its own
	 * capacity.
	 * <p>
	 * AWS Emulator enforces capacity as DynamoDB does, and a new table has no
	 * unused capacity saved up for bursts. Tests that make many requests quickly
	 * can use {@link #TEST_CAPACITY_UNITS}, so they test their own behaviour rather
	 * than the table's capacity.
	 *
	 * @param tableName     Name of the table.
	 * @param readCapacity  Read capacity units.
	 * @param writeCapacity Write capacity units.
	 * @return <code>this</code>.
	 */
	public DynamoDbExtension keyValueTable(String tableName, long readCapacity, long writeCapacity) {
		return this.setup(
				(client) -> DynamoDbKeyValueStore.createTable(client, tableName, readCapacity, writeCapacity));
	}

	/**
	 * Resource type of a DynamoDB table, for
	 * <code>AwsEmulatorExtension.adjust</code>.
	 */
	public static final String TABLE_TYPE = "AWS::DynamoDB::Table";

	/**
	 * <p>
	 * Sets the capacity of the tables an application's compile describes, for
	 * <code>AwsEmulatorExtension.adjust</code>:
	 *
	 * <pre>
	 * new AwsEmulatorExtension().adjust(DynamoDbExtension.TABLE_TYPE, DynamoDbExtension.capacity(25, 25))
	 * </pre>
	 *
	 * @param readCapacity  Read capacity units.
	 * @param writeCapacity Write capacity units.
	 * @return Change to the table's properties.
	 */
	public static java.util.function.Consumer<java.util.Map<String, Object>> capacity(long readCapacity,
			long writeCapacity) {
		return (properties) -> properties.put("ProvisionedThroughput",
				java.util.Map.of("ReadCapacityUnits", readCapacity, "WriteCapacityUnits", writeCapacity));
	}

	/**
	 * Capacity for tests that make many requests quickly: the whole DynamoDB
	 * Always Free allowance. Not for deployment, where it is shared by every
	 * table.
	 */
	public static final long TEST_CAPACITY_UNITS = 25;

	/**
	 * Adds set up, such as creating a table for direct use of the
	 * {@link DynamoDbClient}.
	 *
	 * @param setup Set up with the {@link DynamoDbClient}.
	 * @return <code>this</code>.
	 */
	public DynamoDbExtension setup(Consumer<DynamoDbClient> setup) {
		this.setups.add(setup);
		return this;
	}

	/**
	 * Obtains the {@link DynamoDbClient} connected to the emulator. Only available
	 * while loaded.
	 *
	 * @return {@link DynamoDbClient}.
	 */
	public DynamoDbClient getDynamoDbClient() {
		if (this.client == null) {
			throw new IllegalStateException("DynamoDB not loaded");
		}
		return this.client;
	}

	/**
	 * Creates the tables in the emulator.
	 */
	protected void load() {

		// Avoid loading if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		// Note the existing tables, so only new tables are deleted
		this.client = this.emulator.client(DynamoDbClient.builder());
		this.existingTables.clear();
		this.existingTables.addAll(this.client.listTablesPaginator().tableNames().stream().toList());

		// Set up the tables
		for (Consumer<DynamoDbClient> setup : this.setups) {
			setup.accept(this.client);
		}

		// Connect DynamoDB to the emulator
		DynamoDbConnect.setDynamoDbClientFactory(() -> this.emulator.client(DynamoDbClient.builder()));
	}

	/**
	 * Deletes the tables created while loaded.
	 */
	protected void unload() {

		// Avoid unloading if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		try {
			if (this.client != null) {
				for (String tableName : this.client.listTablesPaginator().tableNames()) {
					if (!this.existingTables.contains(tableName)) {
						try {
							this.client.deleteTable((request) -> request.tableName(tableName));
						} catch (ResourceNotFoundException ex) {
							// Already deleted by the test
						}
					}
				}
				this.client.close();
			}
		} finally {
			this.client = null;
			DynamoDbConnect.setDynamoDbClientFactory(null);
		}
	}

	/*
	 * ================== Extension ===================
	 */

	@Override
	public void beforeAll(ExtensionContext context) throws Exception {
		this.load();
		this.isEach = false;
	}

	@Override
	public void beforeEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.load();
		}
	}

	@Override
	public void afterEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.unload();
		}
	}

	@Override
	public void afterAll(ExtensionContext context) throws Exception {
		if (!this.isEach) {
			this.unload();
		}
	}

}
