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
