package net.officefloor.cloud.dynamodb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.TableDescription;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveDescription;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;
import net.officefloor.cloud.store.StoreBusyException;
import software.amazon.awssdk.core.client.config.SdkAdvancedClientOption;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ProvisionedThroughputExceededException;

/**
 * Tests the {@link DynamoDbKeyValueStore} against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class DynamoDbKeyValueStoreTest {

	private static final String TABLE = "test-store";

	private static final String BUSY_TABLE = "test_busy_store";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final DynamoDbExtension dynamo = new DynamoDbExtension(emulator).keyValueTable(TABLE)
			.keyValueTable(BUSY_TABLE, 1, 1);

	/**
	 * {@link Clock} the test moves forward.
	 */
	private static class TestClock extends Clock {

		private volatile Instant now = Instant.parse("2026-11-28T00:00:00Z");

		private void advance(Duration duration) {
			this.now = this.now.plus(duration);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Instant instant() {
			return this.now;
		}
	}

	private TestClock clock;

	private DynamoDbKeyValueStore store;

	private String key;

	@BeforeEach
	public void setUp() {
		this.clock = new TestClock();
		this.store = new DynamoDbKeyValueStore(dynamo.getDynamoDbClient(), TABLE, this.clock);
		this.key = UUID.randomUUID().toString();
	}

	private Instant inOneHour() {
		return this.clock.instant().plus(Duration.ofHours(1));
	}

	@UsesAwsEmulatorTest
	public void tableUsesFixedCapacityAndTimeToLive() {
		TableDescription table = dynamo.getDynamoDbClient().describeTable((request) -> request.tableName(TABLE))
				.table();
		assertEquals(BillingMode.PROVISIONED, table.billingModeSummary() == null ? BillingMode.PROVISIONED
				: table.billingModeSummary().billingMode(), "Should be fixed capacity");
		assertEquals(5, table.provisionedThroughput().readCapacityUnits());
		assertEquals(5, table.provisionedThroughput().writeCapacityUnits());
		TimeToLiveDescription ttl = dynamo.getDynamoDbClient()
				.describeTimeToLive((request) -> request.tableName(TABLE)).timeToLiveDescription();
		assertTrue((ttl.timeToLiveStatus() == TimeToLiveStatus.ENABLED)
				|| (ttl.timeToLiveStatus() == TimeToLiveStatus.ENABLING), "Should have time to live");
		assertEquals(DynamoDbKeyValueStore.EXPIRES_AT_ATTRIBUTE, ttl.attributeName());

		// Creating again does nothing
		DynamoDbKeyValueStore.createTable(dynamo.getDynamoDbClient(), TABLE, 5, 5);
	}

	@UsesAwsEmulatorTest
	public void putAndGet() {
		this.store.put(this.key, Map.of("user", "daniel", "role", "admin"), this.inOneHour());
		assertEquals(Optional.of(Map.of("user", "daniel", "role", "admin")), this.store.get(this.key));
	}

	@UsesAwsEmulatorTest
	public void emptyValues() {
		this.store.put(this.key, Map.of(), null);
		assertEquals(Optional.of(Map.of()), this.store.get(this.key));
	}

	@UsesAwsEmulatorTest
	public void getMissing() {
		assertEquals(Optional.empty(), this.store.get(this.key));
	}

	@UsesAwsEmulatorTest
	public void putReplaces() {
		this.store.put(this.key, Map.of("a", "1"), this.inOneHour());
		this.store.put(this.key, Map.of("b", "2"), this.inOneHour());
		assertEquals(Optional.of(Map.of("b", "2")), this.store.get(this.key));
	}

	@UsesAwsEmulatorTest
	public void putIfAbsent() {
		assertTrue(this.store.putIfAbsent(this.key, Map.of("a", "1"), this.inOneHour()), "Should store");
		assertFalse(this.store.putIfAbsent(this.key, Map.of("a", "2"), this.inOneHour()), "Should not replace");
		assertEquals(Optional.of(Map.of("a", "1")), this.store.get(this.key));
	}

	@UsesAwsEmulatorTest
	public void putIfAbsentWithoutExpiry() {
		assertTrue(this.store.putIfAbsent(this.key, Map.of("a", "1"), null), "Should store");
		this.clock.advance(Duration.ofDays(1000));
		assertFalse(this.store.putIfAbsent(this.key, Map.of("a", "2"), null), "Never expires");
	}

	@UsesAwsEmulatorTest
	public void putIfAbsentReplacesExpired() {
		this.store.put(this.key, Map.of("a", "1"), this.inOneHour());
		this.clock.advance(Duration.ofHours(2));
		assertTrue(this.store.putIfAbsent(this.key, Map.of("a", "2"), this.inOneHour()),
				"Should replace expired entry");
		assertEquals(Optional.of(Map.of("a", "2")), this.store.get(this.key));
	}

	@UsesAwsEmulatorTest
	public void replace() {
		this.store.put(this.key, Map.of("a", "1"), this.inOneHour());
		assertTrue(this.store.replace(this.key, Map.of("a", "2"), this.inOneHour()), "Should replace");
		assertEquals(Optional.of(Map.of("a", "2")), this.store.get(this.key));
	}

	@UsesAwsEmulatorTest
	public void replaceMissingDoesNotCreate() {
		assertFalse(this.store.replace(this.key, Map.of("a", "1"), this.inOneHour()), "Nothing to replace");
		assertEquals(Optional.empty(), this.store.get(this.key), "Should not create");
	}

	@UsesAwsEmulatorTest
	public void replaceDeletedDoesNotBringBack() {
		this.store.put(this.key, Map.of("a", "1"), this.inOneHour());
		this.store.delete(this.key);
		assertFalse(this.store.replace(this.key, Map.of("a", "2"), this.inOneHour()), "Was deleted");
		assertEquals(Optional.empty(), this.store.get(this.key), "Should stay deleted");
	}

	@UsesAwsEmulatorTest
	public void replaceExpiredDoesNotBringBack() {
		this.store.put(this.key, Map.of("a", "1"), this.inOneHour());
		this.clock.advance(Duration.ofHours(2));
		assertFalse(this.store.replace(this.key, Map.of("a", "2"), this.inOneHour()), "Has expired");
		assertEquals(Optional.empty(), this.store.get(this.key), "Should stay expired");
	}

	@UsesAwsEmulatorTest
	public void replaceWithoutExpiry() {
		this.store.put(this.key, Map.of("a", "1"), null);
		assertTrue(this.store.replace(this.key, Map.of("a", "2"), null), "Never expires");
	}

	@UsesAwsEmulatorTest
	public void expired() {
		this.store.put(this.key, Map.of("a", "1"), this.inOneHour());
		this.clock.advance(Duration.ofMinutes(59));
		assertTrue(this.store.get(this.key).isPresent(), "Should be live before expiry");
		this.clock.advance(Duration.ofMinutes(1));
		assertEquals(Optional.empty(), this.store.get(this.key), "Should be absent once expired");

		// Still in the table until time to live removes it
		assertTrue(dynamo.getDynamoDbClient().getItem((request) -> request.tableName(TABLE)
				.key(Map.of(DynamoDbKeyValueStore.KEY_ATTRIBUTE,
						AttributeValue.fromS(this.key))))
				.hasItem(), "Expired item remains until swept");
	}

	@UsesAwsEmulatorTest
	public void delete() {
		this.store.put(this.key, Map.of("a", "1"), this.inOneHour());
		this.store.delete(this.key);
		assertEquals(Optional.empty(), this.store.get(this.key));

		// Deleting again does nothing
		this.store.delete(this.key);
	}

	@UsesAwsEmulatorTest
	public void invalidInput() {
		assertThrows(IllegalArgumentException.class, () -> this.store.get(""));
		assertThrows(IllegalArgumentException.class, () -> this.store.get(null));
		assertThrows(IllegalArgumentException.class, () -> this.store.put(this.key, null, null));
		HashMap<String, String> nullValue = new HashMap<>();
		nullValue.put("a", null);
		assertThrows(IllegalArgumentException.class, () -> this.store.put(this.key, nullValue, null));
	}

	@UsesAwsEmulatorTest
	public void busyWhenCapacityUsedUp() {
		// Client without the AWS SDK's own retries, so the throttling shows at once
		DynamoDbClient noRetry = emulator.configure(DynamoDbClient.builder())
				.overrideConfiguration((override) -> override
						.putAdvancedOption(SdkAdvancedClientOption.DISABLE_HOST_PREFIX_INJECTION, true)
						.retryStrategy(AwsRetryStrategy.doNotRetry()))
				.build();
		try {
			DynamoDbKeyValueStore busy = new DynamoDbKeyValueStore(noRetry, BUSY_TABLE, Clock.systemUTC());
			Map<String, String> large = Map.of("value", "x".repeat(20_000));
			StoreBusyException ex = assertThrows(StoreBusyException.class, () -> {
				for (int i = 0; i < 100; i++) {
					busy.put("key-" + i, large, null);
				}
			}, "One write unit a second must run out");
			assertTrue(ex.getCause() instanceof ProvisionedThroughputExceededException, String.valueOf(ex.getCause()));
			assertFalse(ex.getMessage().contains("xxxx"), "Never shows the values");
		} finally {
			noRetry.close();
		}
	}

	@UsesAwsEmulatorTest
	public void toStringHidesValues() {
		this.store.put(this.key, Map.of("token", "secret-value"), this.inOneHour());
		assertFalse(this.store.toString().contains("secret-value"));
		assertEquals("KeyValueStore[" + TABLE + "]", this.store.toString());
	}

}
