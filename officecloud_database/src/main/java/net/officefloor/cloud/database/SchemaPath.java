package net.officefloor.cloud.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

import javax.sql.DataSource;

import org.flywaydb.core.api.MigrationVersion;

import net.officefloor.cloud.database.MigrationException.Reason;

/**
 * <p>
 * Checks a release's migrations can be applied while the code that is live
 * keeps running, on the PostgreSQL standing in for DSQL, before anything is
 * deployed.
 * <p>
 * The start is the application's version: the migrations the code that is
 * live went live with. Migrations in the live database's history beyond it,
 * from a release that failed after migrating, are fixed, so the release may
 * only follow them. The path runs from the start, through each fixed
 * migration, to each of the release's new migrations, the latest last. A
 * deploy may stop after any of them, leaving the code that is live running
 * there, so it must match the tables, with Hibernate's <code>validate</code>,
 * at every level of the path.
 * <p>
 * The tables made along the path are then compared with those made by all the
 * release's migrations from empty, so the end does not hang on the path taken.
 * <p>
 * The database is cleared before and after, so give one used for nothing else.
 *
 * @author Daniel Sagenschneider
 */
public class SchemaPath {

	/**
	 * Checks the release's migrations.
	 *
	 * @param database  {@link DataSource} to a database used only for the check.
	 * @param clear     Clears the database, removing its tables and Flyway's
	 *                  history.
	 * @param live      {@link Migrations} the code that is live went live with.
	 * @param applied   Migrations in the live database's history, in the order
	 *                  applied. A checksum not known is not checked.
	 * @param release   {@link Migrations} of the release.
	 * @param liveCode  {@link ClassLoader} of the code that is live, holding its
	 *                  entities.
	 * @param progress  Told each step, in plain words.
	 * @return Files of the migrations along the path, after the start, in the
	 *         order applied.
	 * @throws MigrationException If the release's migrations can not be applied
	 *                            while the code that is live keeps running.
	 * @throws Exception          If fails to check.
	 */
	public static List<String> check(DataSource database, Clear clear, Migrations live,
			List<DatabaseMigration.History> applied, Migrations release, ClassLoader liveCode,
			Consumer<String> progress) throws MigrationException, Exception {

		// The release's migrations by version
		Map<String, String> releaseFiles = byVersion(release);
		Map<String, String> liveFiles = byVersion(live);

		// What went live and what is applied must be kept as it was
		progress.accept("Checking the migrations already applied are kept as they were");
		clear.clear();
		// Locally, the stand in applied its own text, so its checksum also matches
		Map<String, Integer> releaseChecksums = DatabaseMigration.checksums(database, release);
		Map<String, Integer> standInChecksums = DatabaseMigration.checksums(database, release.forLocalStandIn());
		Map<String, Integer> liveChecksums = DatabaseMigration.checksums(database, live);
		for (Map.Entry<String, String> entry : liveFiles.entrySet()) {
			kept(entry.getKey(), entry.getValue(), liveChecksums.get(entry.getKey()), releaseFiles, releaseChecksums,
					releaseChecksums);
		}
		for (DatabaseMigration.History history : applied) {
			kept(history.version(), history.script(), history.checksum(), releaseFiles, releaseChecksums,
					standInChecksums);
		}

		// The path: from the start, through each fixed, to each new, the latest last
		Set<String> fixed = new TreeSet<>(VERSION_ORDER);
		for (DatabaseMigration.History history : applied) {
			if (!liveFiles.containsKey(history.version())) {
				fixed.add(history.version());
			}
		}
		Set<String> added = new TreeSet<>(VERSION_ORDER);
		for (String version : releaseFiles.keySet()) {
			if (!liveFiles.containsKey(version) && !fixed.contains(version)) {
				added.add(version);
			}
		}
		List<String> path = new ArrayList<>(fixed);
		path.addAll(added);

		// Along the path, checking the code that is live at each level
		clear.clear();
		Map<String, Object> level = new LinkedHashMap<>();
		for (String version : liveFiles.keySet()) {
			String file = releaseFiles.get(version);
			level.put(file, release.getScripts().get(file));
		}
		DatabaseMigration.migrate(database, Migrations.load(level).forLocalStandIn(), (message) -> {
		});
		try {
			SchemaValidation.validate(database, liveCode, (message) -> {
			});
		} catch (MigrationException ex) {
			throw new IllegalStateException("The code that is live does not match its own migrations, so the path"
					+ " from it can not be checked: " + ex.getMessage(), ex);
		}
		List<String> steps = new ArrayList<>();
		for (String version : path) {
			String file = releaseFiles.get(version);
			level.put(file, release.getScripts().get(file));
			progress.accept("Checking the code that is live still runs after " + file);
			DatabaseMigration.migrate(database, Migrations.load(level).forLocalStandIn(), (message) -> {
			});
			try {
				SchemaValidation.validate(database, liveCode, (message) -> {
				});
			} catch (MigrationException ex) {
				throw new MigrationException(Reason.SCHEMA_CLEANED_TOO_SOON, file, "After migration " + file
						+ ", the code that is live no longer matches the database: " + cause(ex.getMessage())
						+ ". Keep what the code that is live maps. Stop mapping it in one release, and remove it in a"
						+ " later release, once the release no longer mapping it is live", ex);
			}
			steps.add(file);
		}
		Map<String, Map<String, String>> alongPath = tables(database);

		// From empty, so the end does not hang on the path taken
		progress.accept("Checking the migrations make the same tables from empty");
		clear.clear();
		DatabaseMigration.migrate(database, release.forLocalStandIn(), (message) -> {
		});
		Map<String, Map<String, String>> fromEmpty = tables(database);
		String difference = difference(alongPath, fromEmpty);
		clear.clear();
		if (difference != null) {
			throw new MigrationException(Reason.SCHEMA_PATH_DIFFERS, null, "The tables differ by the path taken: "
					+ difference + ". Make the migrations give the same tables however many were already applied",
					null);
		}
		return steps;
	}

	/**
	 * Clears the database used for the check.
	 */
	@FunctionalInterface
	public static interface Clear {

		/**
		 * Removes the database's tables and Flyway's history.
		 *
		 * @throws Exception If fails to clear.
		 */
		void clear() throws Exception;
	}

	/**
	 * Orders versions as Flyway does.
	 */
	private static final Comparator<String> VERSION_ORDER = Comparator.comparing(MigrationVersion::fromVersion);

	/**
	 * Obtains the files of the migrations by their version, in order.
	 */
	private static Map<String, String> byVersion(Migrations migrations) {
		Map<String, String> files = new TreeMap<>(VERSION_ORDER);
		for (String file : migrations.getScripts().keySet()) {
			files.put(DatabaseMigration.version(file), file);
		}
		return files;
	}

	/**
	 * Checks a migration already applied is kept in the release as it was.
	 */
	private static void kept(String version, String file, Integer checksum, Map<String, String> releaseFiles,
			Map<String, Integer> releaseChecksums, Map<String, Integer> standInChecksums) throws MigrationException {
		String kept = releaseFiles.get(version);
		if (kept == null) {
			throw new MigrationException(Reason.MIGRATION_MISSING, file, "Migration " + file
					+ " is already applied to the database that is live, but is gone. Put it back as it was", null);
		}
		if ((checksum != null) && !checksum.equals(releaseChecksums.get(version))
				&& !checksum.equals(standInChecksums.get(version))) {
			throw new MigrationException(Reason.MIGRATION_CHANGED, kept, "Migration " + kept
					+ " differs from what is already applied to the database that is live. Put it back as it was,"
					+ " and make the change in a new migration", null);
		}
	}

	/**
	 * Obtains the tables and their columns, with each column's type and whether
	 * it allows nulls, leaving out Flyway's history.
	 */
	private static Map<String, Map<String, String>> tables(DataSource database) throws Exception {
		Map<String, Map<String, String>> tables = new TreeMap<>();
		try (Connection connection = database.getConnection();
				PreparedStatement select = connection.prepareStatement(
						"SELECT table_name, column_name, data_type, is_nullable FROM information_schema.columns"
								+ " WHERE table_schema = current_schema() AND table_name <> ?"
								+ " ORDER BY table_name, column_name")) {
			select.setString(1, DatabaseMigration.HISTORY_TABLE);
			try (ResultSet rows = select.executeQuery()) {
				while (rows.next()) {
					tables.computeIfAbsent(rows.getString("table_name"), (table) -> new TreeMap<>()).put(
							rows.getString("column_name"),
							rows.getString("data_type") + ("YES".equals(rows.getString("is_nullable")) ? "" : " not null"));
				}
			}
		}
		return tables;
	}

	/**
	 * Says the first difference between the tables, or <code>null</code> when
	 * the same.
	 */
	static String difference(Map<String, Map<String, String>> alongPath, Map<String, Map<String, String>> fromEmpty) {
		Set<String> names = new TreeSet<>(alongPath.keySet());
		names.addAll(fromEmpty.keySet());
		for (String table : names) {
			Map<String, String> path = alongPath.get(table);
			Map<String, String> empty = fromEmpty.get(table);
			if (path == null) {
				return "the table " + table + " is made only from empty";
			} else if (empty == null) {
				return "the table " + table + " is made only along the path from what is live";
			}
			Set<String> columns = new TreeSet<>(path.keySet());
			columns.addAll(empty.keySet());
			for (String column : columns) {
				String pathColumn = path.get(column);
				String emptyColumn = empty.get(column);
				if (pathColumn == null) {
					return "the column " + table + "." + column + " is made only from empty";
				} else if (emptyColumn == null) {
					return "the column " + table + "." + column + " is made only along the path from what is live";
				} else if (!pathColumn.equals(emptyColumn)) {
					return "the column " + table + "." + column + " is " + pathColumn
							+ " along the path from what is live, but " + emptyColumn + " from empty";
				}
			}
		}
		return null;
	}

	/**
	 * Obtains what does not match from the message of the check.
	 */
	private static String cause(String message) {
		int index = (message == null) ? -1 : message.indexOf(": ");
		String cause = (index < 0) ? message : message.substring(index + 2);
		int write = (cause == null) ? -1 : cause.lastIndexOf(". Write a migration");
		return (write < 0) ? cause : cause.substring(0, write);
	}

	/**
	 * All access via static methods.
	 */
	private SchemaPath() {
	}

}
