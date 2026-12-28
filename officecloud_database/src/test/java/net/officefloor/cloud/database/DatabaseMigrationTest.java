package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.postgresql.ds.PGSimpleDataSource;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.database.MigrationException.Reason;
import net.officefloor.cloud.database.test.LocalDatabaseExtension;

/**
 * Tests {@link DatabaseMigration} against the PostgreSQL standing in for DSQL.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseMigrationTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final LocalDatabaseExtension database = new LocalDatabaseExtension(emulator);

	private static final String V1 = "CREATE TABLE item (id UUID PRIMARY KEY, name TEXT);";

	private static final String V2 = "ALTER TABLE item ADD COLUMN price NUMERIC(10, 2);";

	private static final String V3 = "CREATE INDEX ASYNC item_name ON item (name);";

	private final List<String> progress = new ArrayList<>();

	@BeforeEach
	public void clear() throws Exception {
		database.clear();
	}

	@UsesAwsEmulatorTest
	public void applyInOrder() throws Exception {
		List<DatabaseMigration.Applied> applied = this.migrate("V1__create_item.sql", V1, "V2__add_price.sql", V2,
				"V3__index_name.sql", V3);
		assertEquals(List.of(new DatabaseMigration.Applied("1", "create item", "V1__create_item.sql"),
				new DatabaseMigration.Applied("2", "add price", "V2__add_price.sql"),
				new DatabaseMigration.Applied("3", "index name", "V3__index_name.sql")), applied);
		assertEquals(List.of("Applied migration V1__create_item.sql", "Applied migration V2__add_price.sql",
				"Applied migration V3__index_name.sql"), this.progress);
		assertTrue(this.hasColumn("price"), "Should add column");
		assertTrue(this.hasIndex("item_name"), "Should make index, without ASYNC locally");
	}

	@UsesAwsEmulatorTest
	public void applyOnlyNew() throws Exception {
		this.migrate("V1__create_item.sql", V1);
		this.progress.clear();
		assertEquals(List.of(), this.migrate("V1__create_item.sql", V1));
		assertEquals(List.of("The database is up to date"), this.progress);
		List<DatabaseMigration.Applied> applied = this.migrate("V1__create_item.sql", V1, "V2__add_price.sql", V2);
		assertEquals(List.of(new DatabaseMigration.Applied("2", "add price", "V2__add_price.sql")), applied);
	}

	@UsesAwsEmulatorTest
	public void changed() throws Exception {
		this.migrate("V1__create_item.sql", V1);
		MigrationException ex = assertThrows(MigrationException.class,
				() -> this.migrate("V1__create_item.sql", "CREATE TABLE item (id UUID PRIMARY KEY, label TEXT);"));
		assertEquals(Reason.MIGRATION_CHANGED, ex.getReason());
		assertEquals("V1__create_item.sql", ex.getMigration());
		assertEquals("migration_changed", ex.getReason().getStatus());
	}

	@UsesAwsEmulatorTest
	public void missing() throws Exception {
		this.migrate("V1__create_item.sql", V1, "V2__add_price.sql", V2);
		MigrationException ex = assertThrows(MigrationException.class, () -> this.migrate("V1__create_item.sql", V1));
		assertEquals(Reason.MIGRATION_MISSING, ex.getReason());
		assertTrue(ex.getMessage().contains("version 2"), "Should name version: " + ex.getMessage());
	}

	@UsesAwsEmulatorTest
	public void outOfOrder() throws Exception {
		this.migrate("V1__create_item.sql", V1, "V3__index_name.sql", V3);
		MigrationException ex = assertThrows(MigrationException.class, () -> this.migrate("V1__create_item.sql", V1,
				"V2__add_price.sql", V2, "V3__index_name.sql", V3));
		assertEquals(Reason.MIGRATION_OUT_OF_ORDER, ex.getReason());
		assertEquals("V2__add_price.sql", ex.getMigration());
	}

	@UsesAwsEmulatorTest
	public void failed() throws Exception {
		this.migrate("V1__create_item.sql", V1);
		MigrationException ex = assertThrows(MigrationException.class, () -> this.migrate("V1__create_item.sql", V1,
				"V2__add_price.sql", "ALTER TABLE missing ADD COLUMN price NUMERIC(10, 2);"));
		assertEquals(Reason.MIGRATION_FAILED, ex.getReason());
		assertFalse(this.hasColumn("price"), "Rolled back");

		// Corrected, it is applied
		assertEquals(List.of(new DatabaseMigration.Applied("2", "add price", "V2__add_price.sql")),
				this.migrate("V1__create_item.sql", V1, "V2__add_price.sql", V2));
	}

	@UsesAwsEmulatorTest
	public void tryAgainFailedOnDsql() throws Exception {
		this.migrate("V1__create_item.sql", V1);

		// DSQL rolls a failed migration back whole, leaving its row marked failed
		try (Connection connection = database.getConnection()) {
			connection.createStatement().execute("INSERT INTO " + DatabaseMigration.HISTORY_TABLE
					+ " (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)"
					+ " VALUES (2, '2', 'add price', 'SQL', 'V2__add_price.sql', 1, 'admin', 1, false)");
		}

		// Tried again
		this.progress.clear();
		assertEquals(List.of(new DatabaseMigration.Applied("2", "add price", "V2__add_price.sql")),
				this.migrate("V1__create_item.sql", V1, "V2__add_price.sql", V2));
		assertEquals("Trying again the migration that failed before", this.progress.get(0));
		assertTrue(this.hasColumn("price"), "Should add column");
	}

	@UsesAwsEmulatorTest
	public void refusedLocally() throws Exception {
		MigrationException ex = assertThrows(MigrationException.class,
				() -> this.migrate("V1__create_item.sql", V1 + "\n" + V2));
		assertEquals(Reason.MIGRATION_REFUSED, ex.getReason());
		assertFalse(this.hasTable(), "Nothing applied");
	}

	private List<DatabaseMigration.Applied> migrate(String... nameScripts) throws Exception {
		Map<String, Object> scripts = new LinkedHashMap<>();
		for (int i = 0; i < nameScripts.length; i += 2) {
			scripts.put(nameScripts[i], nameScripts[i + 1]);
		}
		Migrations local = Migrations.load(scripts).forLocalStandIn();
		return DatabaseMigration.migrate(dataSource(), local, this.progress::add);
	}

	private static DataSource dataSource() {
		PGSimpleDataSource postgres = new PGSimpleDataSource();
		postgres.setServerNames(new String[] { LocalDatabaseExtension.ENDPOINT });
		postgres.setPortNumbers(new int[] { database.getPort() });
		postgres.setDatabaseName(DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE);
		postgres.setUser(DsqlDataSource.ADMIN_USERNAME);
		postgres.setPassword("local");
		return postgres;
	}

	private boolean hasTable() throws Exception {
		try (Connection connection = database.getConnection()) {
			ResultSet rs = connection.createStatement()
					.executeQuery("SELECT 1 FROM information_schema.tables WHERE table_name = 'item'");
			return rs.next();
		}
	}

	private boolean hasColumn(String column) throws Exception {
		try (Connection connection = database.getConnection()) {
			ResultSet rs = connection.createStatement().executeQuery(
					"SELECT 1 FROM information_schema.columns WHERE table_name = 'item' AND column_name = '" + column
							+ "'");
			return rs.next();
		}
	}

	private boolean hasIndex(String index) throws Exception {
		try (Connection connection = database.getConnection()) {
			ResultSet rs = connection.createStatement()
					.executeQuery("SELECT 1 FROM pg_indexes WHERE indexname = '" + index + "'");
			return rs.next();
		}
	}

}
