package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.postgresql.ds.PGSimpleDataSource;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.database.test.LocalDatabaseExtension;

/**
 * Tests {@link SchemaPath}, with the example's <code>Customer</code> as the
 * code that is live, which went live with the example's three migrations.
 *
 * @author Daniel Sagenschneider
 */
public class SchemaPathTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final LocalDatabaseExtension database = new LocalDatabaseExtension(emulator);

	private static final Path EXAMPLE = Path.of("src/test/example");

	private static final String V4 = "V4__create_orders.sql";

	private static final String ORDERS = "CREATE TABLE orders (id UUID PRIMARY KEY, customer UUID);";

	private static final String V5 = "V5__add_orders_total.sql";

	private static final String TOTAL = "ALTER TABLE orders ADD COLUMN total NUMERIC(10, 2);";

	private final List<String> progress = new ArrayList<>();

	@BeforeEach
	public void clear() throws Exception {
		database.clear();
	}

	/**
	 * Ensures new migrations the code that is live still runs on pass, along
	 * the path in order.
	 */
	@UsesAwsEmulatorTest
	public void added() throws Exception {
		assertEquals(List.of(V4, V5), this.check(List.of(), V4, ORDERS, V5, TOTAL));
		assertTrue(this.progress.contains("Checking the code that is live still runs after " + V4),
				this.progress.toString());
		assertTrue(this.progress.contains("Checking the migrations make the same tables from empty"),
				this.progress.toString());
	}

	/**
	 * Ensures nothing new passes, with an empty path.
	 */
	@UsesAwsEmulatorTest
	public void nothingAdded() throws Exception {
		assertEquals(List.of(), this.check(List.of()));
	}

	/**
	 * Ensures removing a column the code that is live maps fails, naming the
	 * migration, as it must wait for a later release.
	 */
	@UsesAwsEmulatorTest
	public void cleanedTooSoon() throws Exception {
		MigrationException ex = assertThrows(MigrationException.class, () -> this.check(List.of(),
				"V4__remove_customer_email.sql", "ALTER TABLE customer DROP COLUMN email;"));
		assertEquals("schema_cleaned_too_soon", ex.getReason().getStatus());
		assertEquals("V4__remove_customer_email.sql", ex.getMigration());
		assertTrue(ex.getMessage().startsWith("After migration V4__remove_customer_email.sql, the code that is live"
				+ " no longer matches the database: "), ex.getMessage());
		assertTrue(ex.getMessage().contains("email"), ex.getMessage());
	}

	/**
	 * Ensures removing a table the code that is live no longer maps passes, as
	 * its clean up.
	 */
	@UsesAwsEmulatorTest
	public void cleanedUp() throws Exception {
		assertEquals(List.of(V4, "V5__remove_orders.sql"),
				this.check(List.of(), V4, ORDERS, "V5__remove_orders.sql", "DROP TABLE orders;"));
	}

	/**
	 * Ensures a migration the code that is live went live with must be kept as
	 * it was.
	 */
	@UsesAwsEmulatorTest
	public void liveChanged() throws Exception {
		Map<String, Object> release = example();
		release.put("V3__add_customer_newsletter.sql", "ALTER TABLE customer ADD COLUMN newsletter TEXT;");
		MigrationException ex = assertThrows(MigrationException.class, () -> this.check(List.of(), release));
		assertEquals("migration_changed", ex.getReason().getStatus());
		assertEquals("V3__add_customer_newsletter.sql", ex.getMigration());
	}

	/**
	 * Ensures a migration the code that is live went live with must be kept.
	 */
	@UsesAwsEmulatorTest
	public void liveMissing() throws Exception {
		Map<String, Object> release = example();
		release.remove("V3__add_customer_newsletter.sql");
		MigrationException ex = assertThrows(MigrationException.class, () -> this.check(List.of(), release));
		assertEquals("migration_missing", ex.getReason().getStatus());
		assertTrue(ex.getMessage().contains("V3__add_customer_newsletter.sql"), ex.getMessage());
	}

	/**
	 * Ensures a migration applied by a release that failed after migrating is
	 * fixed, so the release follows it.
	 */
	@UsesAwsEmulatorTest
	public void throughFixed() throws Exception {
		List<DatabaseMigration.History> applied = this.applied(V4, ORDERS);
		assertEquals(List.of(V4, V5), this.check(applied, V4, ORDERS, V5, TOTAL));
	}

	/**
	 * Ensures a migration applied by a release that failed after migrating can
	 * not be changed.
	 */
	@UsesAwsEmulatorTest
	public void fixedChanged() throws Exception {
		List<DatabaseMigration.History> applied = this.applied(V4, ORDERS);
		MigrationException ex = assertThrows(MigrationException.class, () -> this.check(applied, V4,
				"CREATE TABLE orders (id UUID PRIMARY KEY, customer UUID, total NUMERIC(10, 2));"));
		assertEquals("migration_changed", ex.getReason().getStatus());
		assertEquals(V4, ex.getMigration());
	}

	/**
	 * Ensures a migration applied by a release that failed after migrating can
	 * not be removed.
	 */
	@UsesAwsEmulatorTest
	public void fixedMissing() throws Exception {
		List<DatabaseMigration.History> applied = this.applied(V4, ORDERS);
		MigrationException ex = assertThrows(MigrationException.class, () -> this.check(applied));
		assertEquals("migration_missing", ex.getReason().getStatus());
		assertTrue(ex.getMessage().contains(V4), ex.getMessage());
	}

	/**
	 * Ensures a checksum not known only places the migration on the path.
	 */
	@UsesAwsEmulatorTest
	public void fixedWithoutChecksum() throws Exception {
		List<DatabaseMigration.History> applied = List.of(new DatabaseMigration.History("4", V4, null));
		assertEquals(List.of(V4, V5), this.check(applied, V4, ORDERS, V5, TOTAL));
	}

	/**
	 * Ensures a new migration older than one fixed fails, as it would never be
	 * applied.
	 */
	@UsesAwsEmulatorTest
	public void olderThanFixed() throws Exception {
		List<DatabaseMigration.History> applied = this.applied("V5__create_orders.sql", ORDERS);
		MigrationException ex = assertThrows(MigrationException.class, () -> this.check(applied,
				"V5__create_orders.sql", ORDERS, "V4__add_customer_phone.sql", "ALTER TABLE customer ADD COLUMN phone TEXT;"));
		assertEquals("migration_out_of_order", ex.getReason().getStatus());
		assertEquals("V4__add_customer_phone.sql", ex.getMigration());
	}

	/**
	 * Ensures the code that is live not matching its own migrations can not be
	 * checked, rather than blaming the release.
	 */
	@UsesAwsEmulatorTest
	public void liveNotMatching() throws Exception {
		Map<String, Object> live = example();
		live.remove("V3__add_customer_newsletter.sql");
		IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> this.check(Migrations.load(live), List.of(), Migrations.load(example())));
		assertTrue(ex.getMessage().startsWith("The code that is live does not match its own migrations"),
				ex.getMessage());
	}

	/**
	 * Ensures the database is left cleared.
	 */
	@UsesAwsEmulatorTest
	public void leftCleared() throws Exception {
		this.check(List.of(), V4, ORDERS);
		assertEquals(List.of(), DatabaseMigration.history(dataSource()));
	}

	/**
	 * Ensures the first difference of the tables is said.
	 */
	@Test
	public void difference() {
		Map<String, Map<String, String>> path = Map.of("orders", Map.of("id", "uuid not null", "total", "numeric"));
		assertNull(SchemaPath.difference(path, path));
		assertEquals("the table customer is made only from empty",
				SchemaPath.difference(path, Map.of("customer", Map.of(), "orders", path.get("orders"))));
		assertEquals("the table orders is made only along the path from what is live",
				SchemaPath.difference(path, Map.of()));
		assertEquals("the column orders.total is made only along the path from what is live",
				SchemaPath.difference(path, Map.of("orders", Map.of("id", "uuid not null"))));
		assertEquals("the column orders.total is numeric along the path from what is live, but text from empty",
				SchemaPath.difference(path, Map.of("orders", Map.of("id", "uuid not null", "total", "text"))));
	}

	/**
	 * Checks the example's migrations with those added.
	 */
	private List<String> check(List<DatabaseMigration.History> applied, String... added) throws Exception {
		Map<String, Object> release = example();
		for (int i = 0; i < added.length; i += 2) {
			release.put(added[i], added[i + 1]);
		}
		return this.check(applied, release);
	}

	private List<String> check(List<DatabaseMigration.History> applied, Map<String, Object> release)
			throws Exception {
		return this.check(Migrations.load(example()), applied, Migrations.load(release));
	}

	private List<String> check(Migrations live, List<DatabaseMigration.History> applied, Migrations release)
			throws Exception {
		try (URLClassLoader liveCode = liveCode()) {
			return SchemaPath.check(dataSource(), database::clear, live, applied, release, liveCode,
					this.progress::add);
		}
	}

	/**
	 * The live database's history once the example's migrations and those given
	 * are applied, with their checksums.
	 */
	private List<DatabaseMigration.History> applied(String... beyond) throws Exception {
		Map<String, Object> all = example();
		for (int i = 0; i < beyond.length; i += 2) {
			all.put(beyond[i], beyond[i + 1]);
		}
		Map<String, Integer> checksums = DatabaseMigration.checksums(dataSource(), Migrations.load(all));
		List<DatabaseMigration.History> applied = new ArrayList<>();
		for (String file : all.keySet()) {
			String version = DatabaseMigration.version(file);
			applied.add(new DatabaseMigration.History(version, file, checksums.get(version)));
		}
		return applied;
	}

	/**
	 * The example's migrations, as the code that is live went live with.
	 */
	private static Map<String, Object> example() throws IOException {
		Map<String, Object> migrations = new LinkedHashMap<>();
		try (var files = Files.list(EXAMPLE.resolve(Migrations.LOCATION))) {
			for (Path file : files.sorted().toList()) {
				migrations.put(file.getFileName().toString(), Files.readString(file));
			}
		}
		return migrations;
	}

	/**
	 * The code that is live, holding only the example's persistence unit.
	 */
	private static URLClassLoader liveCode() throws Exception {
		return new URLClassLoader(new URL[] { EXAMPLE.toUri().toURL() }, SchemaPathTest.class.getClassLoader()) {
			@Override
			public Enumeration<URL> getResources(String name) throws IOException {
				return SchemaValidation.PERSISTENCE_XML.equals(name) ? this.findResources(name)
						: super.getResources(name);
			}
		};
	}

	private static PGSimpleDataSource dataSource() {
		PGSimpleDataSource postgres = new PGSimpleDataSource();
		postgres.setServerNames(new String[] { LocalDatabaseExtension.ENDPOINT });
		postgres.setPortNumbers(new int[] { database.getPort() });
		postgres.setDatabaseName(DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE);
		postgres.setUser(DsqlDataSource.ADMIN_USERNAME);
		postgres.setPassword("local");
		return postgres;
	}

}
