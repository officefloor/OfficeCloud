package net.officefloor.cloud.dynamodb;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.cloud.store.StoreBusyException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ProvisionedThroughputExceededException;
import software.amazon.awssdk.services.dynamodb.model.RequestLimitExceededException;
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;

/**
 * <p>
 * {@link KeyValueStore} kept in a DynamoDB table.
 * <p>
 * Each entry is one item: the key in {@link #KEY_ATTRIBUTE}, the values as a
 * map in {@link #VALUES_ATTRIBUTE}, and the expiry in seconds since the epoch
 * in {@link #EXPIRES_AT_ATTRIBUTE}. DynamoDB's time to live removes expired
 * items, but only within a few days, so every read checks the expiry itself.
 *
 * @author Daniel Sagenschneider
 */
public class DynamoDbKeyValueStore implements KeyValueStore {

	/**
	 * Name of the key attribute, the table's partition key.
	 */
	public static final String KEY_ATTRIBUTE = "pk";

	/**
	 * Name of the attribute holding the values.
	 */
	public static final String VALUES_ATTRIBUTE = "values";

	/**
	 * Name of the expiry attribute, used for the table's time to live.
	 */
	public static final String EXPIRES_AT_ATTRIBUTE = "expiresAt";

	/**
	 * Default read and write capacity units for a table. Fixed capacity is inside
	 * the DynamoDB Always Free allowance of 25 of each, whereas on demand tables
	 * are charged from the first request.
	 */
	public static final long DEFAULT_CAPACITY_UNITS = 5;

	/**
	 * Obtains the setting holding the full name of a table, as deployed.
	 *
	 * @param table Name of the table, as the application gives it, such as
	 *              <code>orders</code>.
	 * @return Name of the setting.
	 */
	public static String tableSetting(String table) {
		return "officecloud.dynamodb." + table + ".table";
	}

	/**
	 * <p>
	 * Obtains the full name of a table, as deployed, from the settings the
	 * deployment produced.
	 * <p>
	 * Without the setting, the table was made by hand, such as by
	 * {@link #createTable(DynamoDbClient, String, long, long)} in a test, so is
	 * named as given.
	 *
	 * @param table    Name of the table, as the application gives it.
	 * @param settings Reads a setting, giving <code>null</code> when not set.
	 * @return Full name of the table.
	 */
	public static String tableName(String table, java.util.function.Function<String, String> settings) {
		String name = settings.apply(tableSetting(table));
		return ((name == null) || name.isBlank()) ? table : name;
	}

	/**
	 * Obtains the full name of a table, as deployed, for work after deployment,
	 * such as seeding it.
	 *
	 * @param table   Name of the table, as the application gives it.
	 * @param context {@link AfterDeploymentContext}.
	 * @return Full name of the table.
	 */
	public static String tableName(String table, AfterDeploymentContext context) {
		return tableName(table, (setting) -> {
			try {
				return context.getSetting(setting);
			} catch (RuntimeException ex) {
				return null; // not set, so made by hand
			}
		});
	}

	/**
	 * <p>
	 * Adds the table for a {@link KeyValueStore} to the template, with the least
	 * access the running application needs to it.
	 * <p>
	 * The table is named after the stack, <code>&lt;stack&gt;-&lt;table&gt;</code>,
	 * as every resource of the application is, so tables of applications in the
	 * same account never clash, and the roles deploying and running it may be
	 * limited to its own tables. The running application is given the full name
	 * in {@link #tableSetting(String)}.
	 *
	 * @param template      {@link CloudFormationTemplate}.
	 * @param tableName     Name of the table, as the application gives it.
	 * @param readCapacity  Read capacity units.
	 * @param writeCapacity Write capacity units.
	 * @return Logical id of the table.
	 */
	public static String addTable(CloudFormationTemplate template, String tableName, long readCapacity,
			long writeCapacity) {
		String logicalId = CloudFormationTemplate.logicalId("Table", tableName);
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("TableName", CloudFormationTemplate.sub("${AWS::StackName}-" + tableName));
		properties.put("BillingMode", "PROVISIONED");
		properties.put("AttributeDefinitions", List.of(Map.of("AttributeName", KEY_ATTRIBUTE, "AttributeType", "S")));
		properties.put("KeySchema", List.of(Map.of("AttributeName", KEY_ATTRIBUTE, "KeyType", "HASH")));
		properties.put("ProvisionedThroughput",
				Map.of("ReadCapacityUnits", readCapacity, "WriteCapacityUnits", writeCapacity));
		properties.put("TimeToLiveSpecification", Map.of("AttributeName", EXPIRES_AT_ATTRIBUTE, "Enabled", true));
		template.addResource(logicalId, "AWS::DynamoDB::Table", properties);
		template.allow(List.of("dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:DeleteItem"),
				CloudFormationTemplate.getAtt(logicalId, "Arn"));
		template.setting(tableSetting(tableName), CloudFormationTemplate.ref(logicalId));
		template.seed("store-" + tableName, StoreSeedType.TYPE, Map.of(StoreSeedType.TABLE_SETTING, tableName));
		return logicalId;
	}

	/**
	 * <p>
	 * Creates the table for a {@link KeyValueStore}, if it does not exist, and
	 * turns on time to live.
	 * <p>
	 * Used to set up AWS Emulator. On AWS the table comes from the deployment.
	 *
	 * @param client        {@link DynamoDbClient}.
	 * @param tableName     Name of the table.
	 * @param readCapacity  Read capacity units.
	 * @param writeCapacity Write capacity units.
	 */
	public static void createTable(DynamoDbClient client, String tableName, long readCapacity, long writeCapacity) {

		// Create the table if not exists
		boolean isExists;
		try {
			client.describeTable((request) -> request.tableName(tableName));
			isExists = true;
		} catch (ResourceNotFoundException ex) {
			isExists = false;
		}
		if (!isExists) {
			client.createTable((request) -> request.tableName(tableName)
					.keySchema(KeySchemaElement.builder().attributeName(KEY_ATTRIBUTE).keyType(KeyType.HASH).build())
					.attributeDefinitions(AttributeDefinition.builder().attributeName(KEY_ATTRIBUTE)
							.attributeType(ScalarAttributeType.S).build())
					.billingMode(BillingMode.PROVISIONED).provisionedThroughput(
							(throughput) -> throughput.readCapacityUnits(readCapacity).writeCapacityUnits(writeCapacity)));
			client.waiter().waitUntilTableExists((request) -> request.tableName(tableName));
		}

		// Turn on time to live if not on
		TimeToLiveStatus ttlStatus = client.describeTimeToLive((request) -> request.tableName(tableName))
				.timeToLiveDescription().timeToLiveStatus();
		if ((ttlStatus != TimeToLiveStatus.ENABLED) && (ttlStatus != TimeToLiveStatus.ENABLING)) {
			client.updateTimeToLive((request) -> request.tableName(tableName)
					.timeToLiveSpecification((ttl) -> ttl.enabled(true).attributeName(EXPIRES_AT_ATTRIBUTE)));
		}
	}

	/**
	 * {@link DynamoDbClient}.
	 */
	private final DynamoDbClient client;

	/**
	 * Name of the table.
	 */
	private final String tableName;

	/**
	 * {@link Clock} to check expiry.
	 */
	private final Clock clock;

	/**
	 * Instantiate.
	 *
	 * @param client    {@link DynamoDbClient}.
	 * @param tableName Name of the table.
	 * @param clock     {@link Clock} to check expiry.
	 */
	public DynamoDbKeyValueStore(DynamoDbClient client, String tableName, Clock clock) {
		this.client = client;
		this.tableName = tableName;
		this.clock = clock;
	}

	/**
	 * Obtains the name of the table.
	 *
	 * @return Name of the table.
	 */
	public String getTableName() {
		return this.tableName;
	}

	/**
	 * Creates the key for the item.
	 *
	 * @param key Key.
	 * @return Key for the item.
	 */
	private static Map<String, AttributeValue> itemKey(String key) {
		if ((key == null) || (key.isEmpty())) {
			throw new IllegalArgumentException("Must provide a key");
		}
		return Map.of(KEY_ATTRIBUTE, AttributeValue.fromS(key));
	}

	/**
	 * Creates the item.
	 *
	 * @param key       Key.
	 * @param values    Values.
	 * @param expiresAt Expiry. May be <code>null</code>.
	 * @return Item.
	 */
	private static Map<String, AttributeValue> item(String key, Map<String, String> values, Instant expiresAt) {
		if (values == null) {
			throw new IllegalArgumentException("Must provide values");
		}
		Map<String, AttributeValue> attributes = new HashMap<>(values.size());
		for (Map.Entry<String, String> entry : values.entrySet()) {
			if ((entry.getKey() == null) || (entry.getValue() == null)) {
				throw new IllegalArgumentException("Value names and values must not be null");
			}
			attributes.put(entry.getKey(), AttributeValue.fromS(entry.getValue()));
		}
		Map<String, AttributeValue> item = new HashMap<>(itemKey(key));
		item.put(VALUES_ATTRIBUTE, AttributeValue.fromM(attributes));
		if (expiresAt != null) {
			item.put(EXPIRES_AT_ATTRIBUTE, AttributeValue.fromN(String.valueOf(expiresAt.getEpochSecond())));
		}
		return item;
	}

	/**
	 * Obtains the current time in seconds since the epoch.
	 *
	 * @return Current time in seconds since the epoch.
	 */
	private long now() {
		return this.clock.instant().getEpochSecond();
	}

	/*
	 * ===================== KeyValueStore ========================
	 */

	/**
	 * Runs a call to DynamoDB, reporting throttling as a
	 * {@link StoreBusyException}. The AWS SDK has already retried by then.
	 *
	 * @param call Call to DynamoDB.
	 * @return Result of the call.
	 * @throws StoreBusyException If DynamoDB is throttling.
	 */
	private static <T> T busy(java.util.function.Supplier<T> call) throws StoreBusyException {
		try {
			return call.get();
		} catch (DynamoDbException ex) {
			if (ex.isThrottlingException() || (ex instanceof ProvisionedThroughputExceededException)
					|| (ex instanceof RequestLimitExceededException)) {
				throw new StoreBusyException(ex);
			}
			throw ex;
		}
	}

	@Override
	public Optional<Map<String, String>> get(String key) {
		return busy(() -> this.read(key));
	}

	/**
	 * Reads the entry.
	 *
	 * @param key Key.
	 * @return Values, or empty if none or expired.
	 */
	private Optional<Map<String, String>> read(String key) {

		// Strongly consistent, so a value just stored is seen
		Map<String, AttributeValue> item = this.client
				.getItem((request) -> request.tableName(this.tableName).key(itemKey(key)).consistentRead(true)).item();
		if ((item == null) || (item.isEmpty())) {
			return Optional.empty();
		}

		// Expired items may remain until removed by time to live
		AttributeValue expiresAt = item.get(EXPIRES_AT_ATTRIBUTE);
		if ((expiresAt != null) && (Long.parseLong(expiresAt.n()) <= this.now())) {
			return Optional.empty();
		}

		// Return the values
		Map<String, String> values = new HashMap<>();
		AttributeValue valuesAttribute = item.get(VALUES_ATTRIBUTE);
		if (valuesAttribute != null) {
			for (Map.Entry<String, AttributeValue> entry : valuesAttribute.m().entrySet()) {
				values.put(entry.getKey(), entry.getValue().s());
			}
		}
		return Optional.of(Collections.unmodifiableMap(values));
	}

	@Override
	public boolean putIfAbsent(String key, Map<String, String> values, Instant expiresAt) {
		return busy(() -> this.write(key, values, expiresAt, "attribute_not_exists(#pk) OR #expiresAt <= :now"));
	}

	@Override
	public void put(String key, Map<String, String> values, Instant expiresAt) {
		busy(() -> this.client.putItem((request) -> request.tableName(this.tableName).item(item(key, values, expiresAt))));
	}

	@Override
	public boolean replace(String key, Map<String, String> values, Instant expiresAt) {
		return busy(() -> this.write(key, values, expiresAt,
				"attribute_exists(#pk) AND (attribute_not_exists(#expiresAt) OR #expiresAt > :now)"));
	}

	@Override
	public void delete(String key) {
		busy(() -> this.client.deleteItem((request) -> request.tableName(this.tableName).key(itemKey(key))));
	}

	/**
	 * Writes the entry if the condition holds.
	 *
	 * @param key       Key.
	 * @param values    Values.
	 * @param expiresAt Expiry.
	 * @param condition Condition.
	 * @return <code>true</code> if written.
	 */
	private boolean write(String key, Map<String, String> values, Instant expiresAt, String condition) {
		try {
			this.client.putItem((request) -> request.tableName(this.tableName).item(item(key, values, expiresAt))
					.conditionExpression(condition)
					.expressionAttributeNames(Map.of("#pk", KEY_ATTRIBUTE, "#expiresAt", EXPIRES_AT_ATTRIBUTE))
					.expressionAttributeValues(Map.of(":now", AttributeValue.fromN(String.valueOf(this.now())))));
			return true;
		} catch (ConditionalCheckFailedException ex) {
			return false;
		}
	}

	/*
	 * ======================= Object ===========================
	 */

	@Override
	public String toString() {
		return "KeyValueStore[" + this.tableName + "]";
	}

}
