package net.officefloor.cloud.dynamodb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.Seed;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;

/**
 * Tests the {@link StoreSeedType} loading a table's seed data into AWS
 * Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class StoreSeedTypeTest {

	private static final String TABLE = "seeded-store";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final DynamoDbExtension dynamo = new DynamoDbExtension(emulator).keyValueTable(TABLE);

	/**
	 * Context of what was deployed: the emulator.
	 */
	private static AfterDeploymentContext context() {
		return new AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				throw new UnsupportedOperationException();
			}

			@Override
			public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
				return emulator.configure(builder);
			}

			@Override
			public Optional<URI> getEndpoint() {
				return Optional.of(emulator.getEndpoint());
			}

			@Override
			public String readSecret(String name) {
				throw new UnsupportedOperationException();
			}

			@Override
			public void writeSecret(String name, String value) {
				throw new UnsupportedOperationException();
			}
		};
	}

	/**
	 * Writes a table's seed data.
	 */
	private static void write(Path seed, String json) throws Exception {
		Path file = StoreSeedType.seedFile(seed, TABLE);
		Files.createDirectories(file.getParent());
		Files.writeString(file, json);
	}

	@Test
	public void describedWithItsTable() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		DynamoDbKeyValueStore.addTable(template, TABLE, 1, 1);
		Seed seed = template.getSeeds().get("store-" + TABLE);
		assertEquals(StoreSeedType.TYPE, seed.getType());
		assertEquals(Map.of(StoreSeedType.TABLE_SETTING, TABLE), seed.getSettings());
	}

	@UsesAwsEmulatorTest
	public void loads(@TempDir Path seed) throws Exception {
		write(seed, """
				{
				  "order-1": { "status": "paid", "total": "12.50" },
				  "order-2": {}
				}""");
		new Seed("store-" + TABLE, StoreSeedType.TYPE, Map.of(StoreSeedType.TABLE_SETTING, TABLE), null).load(seed,
				context());

		DynamoDbKeyValueStore store = new DynamoDbKeyValueStore(dynamo.getDynamoDbClient(), TABLE,
				Clock.systemUTC());
		assertEquals(Map.of("status", "paid", "total", "12.50"), store.get("order-1").orElseThrow());
		assertEquals(Map.of(), store.get("order-2").orElseThrow(), "A key with no fields");
	}

	@UsesAwsEmulatorTest
	public void noSeedDataStartsEmpty(@TempDir Path seed) throws Exception {
		new StoreSeedType().load(Map.of(StoreSeedType.TABLE_SETTING, TABLE), seed, context());
		DynamoDbKeyValueStore store = new DynamoDbKeyValueStore(dynamo.getDynamoDbClient(), TABLE,
				Clock.systemUTC());
		assertTrue(store.get("order-1").isEmpty());
	}

	@UsesAwsEmulatorTest
	public void savesThenRestoresIntoAFreshTable(@TempDir Path saved, @TempDir Path again) throws Exception {
		clear();
		DynamoDbKeyValueStore store = new DynamoDbKeyValueStore(dynamo.getDynamoDbClient(), TABLE,
				Clock.systemUTC());
		store.put("order-1", Map.of("status", "paid", "total", "12.50"), null);
		store.put("order-2", Map.of(), null);
		store.put("session", Map.of("user", "sam"), java.time.Instant.now().plusSeconds(3600));
		StoreSeedType type = new StoreSeedType();
		Map<String, Object> settings = Map.of(StoreSeedType.TABLE_SETTING, TABLE);
		type.save(settings, saved, context());
		assertEquals(Map.of("order-1", Map.of("status", "paid", "total", "12.50"), "order-2", Map.of()),
				StoreSeedType.read(StoreSeedType.seedFile(saved, TABLE)), "Saved as seed data, without what lapses");

		// Restored into a table with nothing in it
		clear();
		type.restore(settings, saved, context());
		assertEquals(Map.of("status", "paid", "total", "12.50"), store.get("order-1").orElseThrow());
		assertTrue(store.get("session").isEmpty(), "Lapses, so never saved");
		type.save(settings, again, context());
		assertEquals(Files.readString(StoreSeedType.seedFile(saved, TABLE)),
				Files.readString(StoreSeedType.seedFile(again, TABLE)), "Saved again the same");
	}

	/**
	 * Empties the table, which the tests share.
	 */
	private static void clear() {
		String table = TABLE;
		for (Map<String, software.amazon.awssdk.services.dynamodb.model.AttributeValue> item : dynamo.getDynamoDbClient()
				.scanPaginator((request) -> request.tableName(table)).items()) {
			dynamo.getDynamoDbClient().deleteItem((request) -> request.tableName(table)
					.key(Map.of(DynamoDbKeyValueStore.KEY_ATTRIBUTE, item.get(DynamoDbKeyValueStore.KEY_ATTRIBUTE))));
		}
	}

	@UsesAwsEmulatorTest
	public void savesNothingOfAnEmptyTable(@TempDir Path saved) throws Exception {
		clear();
		new StoreSeedType().save(Map.of(StoreSeedType.TABLE_SETTING, TABLE), saved, context());
		assertTrue(!Files.exists(StoreSeedType.seedFile(saved, TABLE)));
	}

	@Test
	public void refusesWhatIsNotItsFormat(@TempDir Path seed) throws Exception {
		Path file = StoreSeedType.seedFile(seed, TABLE);
		Files.createDirectories(file.getParent());
		for (String[] bad : new String[][] { { "not json", "not JSON" }, { "[]", "must be an object" },
				{ "{\"a\": 1}", "key a must be an object" }, { "{\"a\": {\"total\": 12.5}}", "field total must be text" },
				{ "{\"\": {}}", "empty key" } }) {
			Files.writeString(file, bad[0]);
			IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
					() -> StoreSeedType.read(file));
			assertTrue(failure.getMessage().contains(bad[1]), failure.getMessage());
			assertTrue(failure.getMessage().contains(TABLE + ".json"), "Names the file");
		}
	}

}
