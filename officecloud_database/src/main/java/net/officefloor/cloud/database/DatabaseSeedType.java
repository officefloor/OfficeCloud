package net.officefloor.cloud.database;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.SeedType;

/**
 * <p>
 * Loads the database's seed data, from <code>database/*.sql</code> of the
 * application's seed folder, after its migrations.
 * <p>
 * Each file only adds data, such as with <code>INSERT</code>, as the schema
 * comes only from the migrations. The files load in the order of their names,
 * each whole or not at all. A cluster other than the default reads
 * <code>database-&lt;cluster&gt;</code>. Only ever loaded into the PostgreSQL
 * standing in for DSQL locally, never into AWS.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseSeedType implements SeedType {

	/**
	 * Type of the seed.
	 */
	public static final String TYPE = "database";

	/**
	 * Folder of the seed folder holding the default cluster's seed data.
	 */
	public static final String FOLDER = "database";

	/**
	 * Setting naming the logical name of the cluster.
	 */
	public static final String SETTING_CLUSTER = "cluster";

	/**
	 * Describes the seed data of a cluster.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param cluster  Logical name of the cluster.
	 */
	public static void describe(CloudFormationTemplate template, String cluster) {
		template.seed("database-" + cluster, TYPE, Map.of(SETTING_CLUSTER, cluster));
	}

	/**
	 * Obtains the folder holding a cluster's seed data.
	 *
	 * @param seed    The application's seed folder.
	 * @param cluster Logical name of the cluster.
	 * @return Folder, which may not exist.
	 */
	public static Path seedFolder(Path seed, String cluster) {
		return seed.resolve(DatabaseDataSourceManagedObjectSource.DEFAULT_CLUSTER.equals(cluster) ? FOLDER
				: FOLDER + "-" + cluster);
	}

	/*
	 * ======================= SeedType ===========================
	 */

	@Override
	public String getType() {
		return TYPE;
	}

	/**
	 * File, in the seed folder of a cluster, of the migrations applied when
	 * saved: a line of each, its script then its checksum, in the order
	 * applied.
	 */
	public static final String HISTORY_FILE = "history.txt";

	/**
	 * Folder, beside {@link #HISTORY_FILE}, holding the script of each migration
	 * applied, as the application has it, so a restore applies those the code
	 * deployed does not have, such as one a failed release left applied.
	 */
	public static final String MIGRATIONS_FOLDER = "migrations";

	/**
	 * Saves each table's rows as seed data, a file of inserts for each table,
	 * with the migrations applied in {@link #HISTORY_FILE}, and the script of each
	 * the application has in {@link #MIGRATIONS_FOLDER}. The schema is never
	 * saved, as it comes only from the migrations. A database with no rows saves
	 * only its history.
	 */
	@Override
	public void save(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception {
		String cluster = cluster(settings);
		javax.sql.DataSource dataSource = MigrateDeploymentType.deployedDataSource(cluster, context);
		List<DatabaseMigration.History> history = DatabaseMigration.history(dataSource);
		if (history.isEmpty()) {
			return; // nothing made yet
		}
		Path folder = seedFolder(saved, cluster);
		Files.createDirectories(folder);
		Files.writeString(folder.resolve(HISTORY_FILE), String.join("\n", applied(history)) + "\n",
				StandardCharsets.UTF_8);
		Map<String, String> scripts = Migrations.read(Thread.currentThread().getContextClassLoader()).getScripts();
		Path migrations = folder.resolve(MIGRATIONS_FOLDER);
		for (DatabaseMigration.History each : history) {
			String script = scripts.get(each.script());
			if (script != null) {
				Files.createDirectories(migrations);
				Files.writeString(migrations.resolve(each.script()), script, StandardCharsets.UTF_8);
			}
		}
		try (Connection connection = dataSource.getConnection()) {
			for (String table : tables(connection)) {
				StringBuilder script = new StringBuilder();
				List<String> columns = new java.util.ArrayList<>();
				try (Statement statement = connection.createStatement();
						java.sql.ResultSet rows = statement.executeQuery("SELECT * FROM " + quoted(table))) {
					java.sql.ResultSetMetaData meta = rows.getMetaData();
					for (int i = 1; i <= meta.getColumnCount(); i++) {
						columns.add(meta.getColumnName(i));
					}
					List<String> inserts = new java.util.ArrayList<>();
					while (rows.next()) {
						StringBuilder values = new StringBuilder();
						for (int i = 1; i <= columns.size(); i++) {
							String value = rows.getString(i);
							values.append((i > 1) ? ", " : "")
									.append((value == null) ? "NULL" : "'" + value.replace("'", "''") + "'");
						}
						inserts.add("INSERT INTO " + quoted(table) + " ("
								+ String.join(", ", columns.stream().map(DatabaseSeedType::quoted).toList())
								+ ") VALUES (" + values + ");\n");
					}
					// In the same order every time, so savedScripts again gives the same
					java.util.Collections.sort(inserts);
					inserts.forEach(script::append);
				}
				if (script.length() > 0) {
					Files.writeString(folder.resolve(table + ".sql"), script.toString(), StandardCharsets.UTF_8);
				}
			}
		}
	}

	/**
	 * Restores the rows saved into the database just deployed, whose
	 * migrations must be those applied when saved. Those after the code
	 * deployed's, such as one a failed release left applied, are applied from
	 * their scripts saved. Each table is emptied first,
	 * as a migration may have added rows, then all is restored whole or not at
	 * all, and each counter of a column made by the database moves past the rows
	 * restored.
	 */
	@Override
	public void restore(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception {
		String cluster = cluster(settings);
		Path folder = seedFolder(saved, cluster);
		Path historyFile = folder.resolve(HISTORY_FILE);
		if (!Files.isRegularFile(historyFile)) {
			return;
		}
		javax.sql.DataSource dataSource = MigrateDeploymentType.deployedDataSource(cluster, context);
		List<String> wanted = Files.readAllLines(historyFile, StandardCharsets.UTF_8).stream()
				.filter((line) -> !line.isBlank()).toList();
		List<String> deployed = applied(DatabaseMigration.history(dataSource));
		if (!wanted.equals(deployed) && isFirstOf(deployed, wanted)) {
			// Those the code deployed does not have, such as one a failed release left
			// applied, from their scripts saved, as the deploy would apply them. Each
			// applied is given too, as a migration applied must have its file
			Map<String, Object> savedScripts = new java.util.TreeMap<>();
			for (String each : wanted) {
				String name = each.substring(0, each.lastIndexOf(' '));
				Path script = folder.resolve(MIGRATIONS_FOLDER).resolve(name);
				if (Files.isRegularFile(script)) {
					savedScripts.put(name, Files.readString(script, StandardCharsets.UTF_8));
				}
			}
			if (savedScripts.size() == wanted.size()) {
				Migrations scripts = Migrations.load(savedScripts);
				context.progress("Applying the migrations saved that the code deployed does not have");
				DatabaseMigration.migrate(dataSource,
						context.getEndpoint().isPresent() ? scripts.forLocalStandIn() : scripts, context::progress);
				deployed = applied(DatabaseMigration.history(dataSource));
			}
		}
		if (!wanted.equals(deployed)) {
			throw new IllegalStateException("The database " + cluster
					+ " deployed did not apply the migrations saved, so is not restored. Saved " + wanted
					+ ", deployed " + deployed);
		}
		List<Path> files;
		try (Stream<Path> listed = Files.list(folder)) {
			files = listed.filter((file) -> file.getFileName().toString().endsWith(".sql")).sorted().toList();
		}
		try (Connection connection = dataSource.getConnection()) {
			connection.setAutoCommit(false);
			try (Statement statement = connection.createStatement()) {
				for (String table : tables(connection)) {
					statement.execute("DELETE FROM " + quoted(table));
				}
				for (Path file : files) {
					String script = Files.readString(file, StandardCharsets.UTF_8);
					int line = Migrations.firstNotData(script);
					if (line > 0) {
						throw new IllegalArgumentException("Saved data " + file.getFileName() + " on line " + line
								+ " does not only add data");
					}
					statement.execute(script);
				}
				List<String[]> counters = new java.util.ArrayList<>();
				try (java.sql.ResultSet columns = statement.executeQuery("SELECT table_name, column_name,"
						+ " pg_get_serial_sequence(quote_ident(table_name), column_name) FROM information_schema.columns"
						+ " WHERE table_schema = current_schema() AND table_name <> '" + DatabaseMigration.HISTORY_TABLE
						+ "' AND pg_get_serial_sequence(quote_ident(table_name), column_name) IS NOT NULL")) {
					while (columns.next()) {
						counters.add(new String[] { columns.getString(1), columns.getString(2), columns.getString(3) });
					}
				}
				for (String[] counter : counters) {
					statement.execute("SELECT setval('" + counter[2].replace("'", "''") + "', COALESCE((SELECT max("
							+ quoted(counter[1]) + ") FROM " + quoted(counter[0]) + "), 0) + 1, false)");
				}
				connection.commit();
			} catch (SQLException | RuntimeException ex) {
				connection.rollback();
				throw ex;
			}
		}
	}

	/**
	 * Each migration applied, as a line of {@link #HISTORY_FILE}.
	 */
	/**
	 * Indicates whether the migrations deployed are the first of those wanted.
	 */
	private static boolean isFirstOf(List<String> deployed, List<String> wanted) {
		return (deployed.size() < wanted.size()) && wanted.subList(0, deployed.size()).equals(deployed);
	}

	private static List<String> applied(List<DatabaseMigration.History> history) {
		return history.stream().map((each) -> each.script() + " " + each.checksum()).toList();
	}

	private static String cluster(Map<String, Object> settings) {
		return (String) settings.getOrDefault(SETTING_CLUSTER, DatabaseDataSourceManagedObjectSource.DEFAULT_CLUSTER);
	}

	/**
	 * Tables holding the application's rows, by name, leaving out Flyway's
	 * history, which only the migrations write.
	 */
	private static List<String> tables(Connection connection) throws SQLException {
		List<String> tables = new java.util.ArrayList<>();
		try (Statement statement = connection.createStatement();
				java.sql.ResultSet rows = statement.executeQuery("SELECT table_name FROM information_schema.tables"
						+ " WHERE table_schema = current_schema() AND table_type = 'BASE TABLE' ORDER BY table_name")) {
			while (rows.next()) {
				if (!DatabaseMigration.HISTORY_TABLE.equals(rows.getString(1))) {
					tables.add(rows.getString(1));
				}
			}
		}
		return tables;
	}

	private static String quoted(String name) {
		return "\"" + name.replace("\"", "\"\"") + "\"";
	}

	@Override
	public void load(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception {
		String cluster = (String) settings.getOrDefault(SETTING_CLUSTER, DatabaseDataSourceManagedObjectSource.DEFAULT_CLUSTER);
		Path folder = seedFolder(seed, cluster);
		if (!Files.isDirectory(folder)) {
			return; // starts empty
		}
		List<Path> files;
		try (Stream<Path> listed = Files.list(folder)) {
			files = listed.filter((file) -> file.getFileName().toString().endsWith(".sql")).sorted().toList();
		}
		if (files.isEmpty()) {
			return;
		}

		// Only ever into the local stand in
		DatabaseConnect.Target local = DatabaseConnect.isLocal() ? DatabaseConnect.getTarget() : null;
		if (local == null) {
			throw new IllegalStateException("Seed data loads only into the database run locally");
		}

		// Each file, whole or not at all
		try (Connection connection = MigrateDeploymentType.localDataSource(local).getConnection()) {
			connection.setAutoCommit(false);
			for (Path file : files) {
				String name = file.getFileName().toString();
				String script = Files.readString(file, StandardCharsets.UTF_8);
				int line = Migrations.firstNotData(script);
				if (line > 0) {
					throw new IllegalArgumentException("Seed data " + name + " on line " + line
							+ " does not only add data. The schema comes only from the migrations");
				}
				try (Statement statement = connection.createStatement()) {
					statement.execute(script);
					connection.commit();
				} catch (SQLException ex) {
					connection.rollback();
					throw new IllegalArgumentException("Seed data " + name + " did not load: " + ex.getMessage(), ex);
				}
			}
		}
	}

}
