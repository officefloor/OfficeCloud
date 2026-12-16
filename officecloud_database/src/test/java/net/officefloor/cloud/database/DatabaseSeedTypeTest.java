package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.database.test.LocalDatabaseExtension;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;

/**
 * Tests the {@link DatabaseSeedType}, loaded after the migrations into the
 * PostgreSQL standing in for DSQL.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseSeedTypeTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final LocalDatabaseExtension database = new LocalDatabaseExtension(emulator);

	private final List<String> progress = new ArrayList<>();

	@BeforeEach
	public void clear() throws Exception {
		database.clear();
	}

	@UsesAwsEmulatorTest
	public void migrateThenSeed(@TempDir Path seed) throws Exception {
		Files.createDirectories(seed.resolve("database"));
		Files.writeString(seed.resolve("database/1-items.sql"),
				"-- The shop's first items\nINSERT INTO item (id, name) VALUES ('00000000-0000-0000-0000-000000000001', 'Tea');\n"
						+ "INSERT INTO item (id, name) VALUES ('00000000-0000-0000-0000-000000000002', 'Coffee; strong');");
		Files.writeString(seed.resolve("database/2-price.sql"),
				"UPDATE item SET price = 4.50 WHERE name = 'Tea';");

		// Migrations, then the seed data, as when run locally
		Map<String, Object> settings = Map.of(MigrateDeploymentType.SETTING_CLUSTER, "database",
				MigrateDeploymentType.SETTING_MIGRATIONS,
				Map.of("V1__create_item.sql", "CREATE TABLE item (id UUID PRIMARY KEY, name TEXT);",
						"V2__add_price.sql", "ALTER TABLE item ADD COLUMN price NUMERIC(10, 2);"));
		new MigrateDeploymentType().run(settings, this.emulatorContext());
		new DatabaseSeedType().load(Map.of(DatabaseSeedType.SETTING_CLUSTER, "database"), seed,
				this.emulatorContext());

		try (Connection connection = database.getConnection()) {
			ResultSet rs = connection.createStatement().executeQuery("SELECT name, price FROM item ORDER BY name");
			assertTrue(rs.next());
			assertEquals("Coffee; strong", rs.getString("name"));
			assertTrue(rs.next());
			assertEquals("Tea", rs.getString("name"));
			assertEquals(new java.math.BigDecimal("4.50"), rs.getBigDecimal("price"));
		}
		assertTrue(this.progress.contains("Applied migration V2__add_price.sql"), this.progress.toString());
	}

	@UsesAwsEmulatorTest
	public void noSeedData(@TempDir Path seed) throws Exception {
		new DatabaseSeedType().load(Map.of(DatabaseSeedType.SETTING_CLUSTER, "database"), seed,
				this.emulatorContext());
	}

	@UsesAwsEmulatorTest
	public void refuseSchemaChange(@TempDir Path seed) throws Exception {
		Files.createDirectories(seed.resolve("database"));
		Files.writeString(seed.resolve("database/items.sql"), "INSERT INTO item (id) VALUES (gen_random_uuid());\n"
				+ "CREATE TABLE other (id UUID);");
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> new DatabaseSeedType()
				.load(Map.of(DatabaseSeedType.SETTING_CLUSTER, "database"), seed, this.emulatorContext()));
		assertEquals("Seed data items.sql on line 2 does not only add data. The schema comes only from the migrations",
				ex.getMessage());
	}

	@UsesAwsEmulatorTest
	public void failedFileLoadsNothing(@TempDir Path seed) throws Exception {
		database.getConnection().createStatement().execute("CREATE TABLE item (id UUID PRIMARY KEY, name TEXT)");
		Files.createDirectories(seed.resolve("database"));
		Files.writeString(seed.resolve("database/items.sql"),
				"INSERT INTO item (id, name) VALUES ('00000000-0000-0000-0000-000000000001', 'Tea');\n"
						+ "INSERT INTO item (id, colour) VALUES ('00000000-0000-0000-0000-000000000002', 'red');");
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> new DatabaseSeedType()
				.load(Map.of(DatabaseSeedType.SETTING_CLUSTER, "database"), seed, this.emulatorContext()));
		assertTrue(ex.getMessage().startsWith("Seed data items.sql did not load: "), ex.getMessage());
		try (Connection connection = database.getConnection()) {
			ResultSet rs = connection.createStatement().executeQuery("SELECT count(*) FROM item");
			rs.next();
			assertEquals(0, rs.getInt(1), "Whole or not at all");
		}
	}

	/**
	 * What deploying to AWS Emulator gives the work.
	 */
	private AfterDeploymentContext emulatorContext() {
		List<String> progress = this.progress;
		return new AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				throw new IllegalStateException("No setting " + name);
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
				throw new IllegalStateException("No secrets");
			}

			@Override
			public void writeSecret(String name, String value) {
				throw new IllegalStateException("No secrets");
			}

			@Override
			public void progress(String message) {
				progress.add(message);
			}
		};
	}

}
