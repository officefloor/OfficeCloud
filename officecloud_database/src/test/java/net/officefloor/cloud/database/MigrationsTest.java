package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.officefloor.cloud.database.MigrationException.Reason;

/**
 * Tests the {@link Migrations}: reading them, and refusing locally what DSQL
 * refuses.
 *
 * @author Daniel Sagenschneider
 */
public class MigrationsTest {

	@Test
	public void readFromClassPath() throws Exception {
		Migrations migrations = Migrations.read(this.getClass().getClassLoader());
		assertEquals(List.of("V1__create_note.sql", "V2__index_note_created.sql"),
				List.copyOf(migrations.getScripts().keySet()));
		assertTrue(migrations.getScripts().get("V1__create_note.sql").contains("CREATE TABLE note"));
	}

	@Test
	public void saveAndLoad() throws Exception {
		Migrations migrations = Migrations.read(this.getClass().getClassLoader());
		assertEquals(migrations.getScripts(), Migrations.load(migrations.save()).getScripts());
	}

	@Test
	public void refuseOtherKinds() {
		for (String name : List.of("R__view.sql", "U1__undo.sql", "V1__create.sql.conf", "beforeMigrate.sql",
				"V1_create.sql", "Vx__create.sql")) {
			MigrationException ex = assertThrows(MigrationException.class,
					() -> Migrations.load(Map.of(name, "SELECT 1;")), name);
			assertEquals(Reason.MIGRATION_REFUSED, ex.getReason());
			assertEquals(name, ex.getMigration());
		}
	}

	@Test
	public void allowVersions() throws Exception {
		Migrations.load(Map.of("V1__a.sql", "", "V2.1__b.sql", "", "V10__c_d.sql", ""));
	}

	@Test
	public void oneSchemaChange() throws Exception {
		assertLocal("CREATE TABLE a (id UUID PRIMARY KEY);", "CREATE TABLE a (id UUID PRIMARY KEY);");
	}

	@Test
	public void onlyDataChanges() throws Exception {
		String data = "INSERT INTO a (id) VALUES ('1');\nUPDATE a SET id = '2';\nDELETE FROM a WHERE id = '3';";
		assertLocal(data, data);
	}

	@Test
	public void refuseTwoSchemaChanges() {
		assertRefused("CREATE TABLE a (id UUID);\n\nALTER TABLE a ADD COLUMN b TEXT;", 3,
				"more than one change to the schema");
	}

	@Test
	public void refuseSchemaAndData() {
		assertRefused("CREATE TABLE a (id UUID);\nINSERT INTO a (id) VALUES ('1');", 2,
				"the schema and the data together");
		assertRefused("INSERT INTO a (id) VALUES ('1');\nALTER TABLE a ADD COLUMN b TEXT;", 2,
				"the schema and the data together");
	}

	@Test
	public void refuseTransaction() {
		assertRefused("BEGIN;\nCREATE TABLE a (id UUID);\nCOMMIT;", 1, "starts or ends a transaction");
		assertRefused("CREATE TABLE a (id UUID);\ncommit", 2, "starts or ends a transaction");
	}

	@Test
	public void refuseIndexWithoutAsync() {
		assertRefused("CREATE INDEX a_b ON a (b);", 1, "without ASYNC");
		assertRefused("CREATE UNIQUE INDEX a_b ON a (b);", 1, "without ASYNC");
	}

	@Test
	public void takeOutAsyncLocally() throws Exception {
		assertLocal("CREATE INDEX ASYNC a_b ON a (b);", "CREATE INDEX a_b ON a (b);");
		assertLocal("-- index\ncreate unique index async if not exists a_b on a (b)",
				"-- index\ncreate unique index if not exists a_b on a (b)");
	}

	@Test
	public void ignoreCommentsAndQuotedText() throws Exception {
		String script = "-- CREATE TABLE b; INSERT INTO b\n/* DROP TABLE c; */\nCREATE TABLE \"x;y\" (v TEXT DEFAULT 'a; INSERT');";
		assertLocal(script, script);
		String data = "INSERT INTO a (v) VALUES ('CREATE TABLE b; DROP TABLE c');";
		assertLocal(data, data);
	}

	@Test
	public void refusedNamesLine() {
		MigrationException ex = assertThrows(MigrationException.class,
				() -> Migrations.load(Map.of("V3__two.sql", "-- first\nCREATE TABLE a (id UUID);\nDROP TABLE b;"))
						.forLocalStandIn());
		assertEquals("Migration V3__two.sql on line 3 holds more than one change to the schema, which DSQL refuses."
				+ " Put each change in a migration of its own", ex.getMessage());
		assertEquals("migration_refused", ex.getReason().getStatus());
	}

	private static void assertLocal(String script, String expected) throws Exception {
		Migrations local = Migrations.load(Map.of("V1__test.sql", script)).forLocalStandIn();
		assertEquals(expected, local.getScripts().get("V1__test.sql"));
	}

	private static void assertRefused(String script, int line, String what) {
		MigrationException ex = assertThrows(MigrationException.class,
				() -> Migrations.load(Map.of("V1__test.sql", script)).forLocalStandIn(), script);
		assertEquals(Reason.MIGRATION_REFUSED, ex.getReason());
		assertEquals("V1__test.sql", ex.getMigration());
		assertTrue(ex.getMessage().startsWith("Migration V1__test.sql on line " + line + " "),
				"Incorrect line: " + ex.getMessage());
		assertTrue(ex.getMessage().contains(what), "Incorrect reason: " + ex.getMessage());
	}

}
