package net.officefloor.cloud.database;

import java.io.Reader;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javax.sql.DataSource;

import org.flywaydb.community.database.dsql.DSQLConfigurationExtension;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.CoreErrorCode;
import org.flywaydb.core.api.ErrorCode;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.ResourceProvider;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.core.api.output.MigrateOutput;
import org.flywaydb.core.api.output.MigrateResult;
import org.flywaydb.core.api.output.ValidateOutput;
import org.flywaydb.core.api.output.ValidateResult;
import org.flywaydb.core.api.resource.LoadableResource;

import net.officefloor.cloud.database.MigrationException.Reason;

/**
 * <p>
 * Applies the database's {@link Migrations} with Flyway, using Redgate's
 * <code>flyway-database-dsql</code> on DSQL.
 * <p>
 * Run once for each deploy, never in each function as it starts, and as the
 * application starts when run locally. Each migration is one transaction, so
 * DSQL applies it whole or not at all. A migration DSQL rolled back leaves only
 * its row in Flyway's history, marked failed, which is removed first, so it is
 * tried again. Flyway's own <code>repair</code> is not used, as it also takes
 * the checksums of changed migrations as correct, hiding a released migration
 * that was changed.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseMigration {

	/**
	 * Flyway's history table.
	 */
	public static final String HISTORY_TABLE = "flyway_schema_history";

	/**
	 * Most tries of a migration DSQL ends as a conflict, such as while an index
	 * made with <code>ASYNC</code> is built.
	 */
	public static final int CONFLICT_RETRIES = 5;

	/**
	 * A migration applied.
	 *
	 * @param version     Version.
	 * @param description Description.
	 * @param file        File of the migration.
	 */
	public static record Applied(String version, String description, String file) {
	}

	/**
	 * A migration in Flyway's history of a database, applied there.
	 *
	 * @param version  Version, as Flyway writes it, such as <code>3</code>.
	 * @param script   File of the migration, such as
	 *                 <code>V3__add_price.sql</code>.
	 * @param checksum Flyway's checksum of the file, or <code>null</code> when
	 *                 not known.
	 */
	public static record History(String version, String script, Integer checksum) {
	}

	/**
	 * Configures Flyway, from the migrations given, never scanning.
	 */
	static Flyway flyway(DataSource dataSource, Migrations migrations) {
		FluentConfiguration configuration = Flyway.configure(DatabaseMigration.class.getClassLoader())
				.dataSource(dataSource).table(HISTORY_TABLE).resourceProvider(new Provider(migrations))
				.locations("classpath:" + Migrations.LOCATION).cleanDisabled(true).validateOnMigrate(false)
				.outOfOrder(false).ignoreMigrationPatterns("*:pending").failOnMissingLocations(false);
		DSQLConfigurationExtension dsql = configuration.getConfigurationExtension(DSQLConfigurationExtension.class);
		dsql.setOccMaxRetries(CONFLICT_RETRIES);
		dsql.setAwaitAsyncIndexes(true);
		return configuration.load();
	}

	/**
	 * Reads the migrations applied to the database, from Flyway's history, only
	 * reading. Those that failed are left out, as DSQL rolled each back whole.
	 *
	 * @param dataSource {@link DataSource} to the database.
	 * @return Each migration applied, in the order applied, or none when nothing
	 *         is applied yet.
	 * @throws MigrationException If the history could not be read.
	 */
	public static List<History> history(DataSource dataSource) throws MigrationException {
		List<History> history = new ArrayList<>();
		try (Connection connection = dataSource.getConnection()) {
			if (!isHistory(connection)) {
				return history;
			}
			try (PreparedStatement select = connection.prepareStatement("SELECT version, script, checksum FROM "
					+ HISTORY_TABLE + " WHERE success = true AND version IS NOT NULL ORDER BY installed_rank");
					ResultSet rows = select.executeQuery()) {
				while (rows.next()) {
					int checksum = rows.getInt("checksum");
					history.add(new History(rows.getString("version"), rows.getString("script"),
							rows.wasNull() ? null : checksum));
				}
			}
		} catch (Exception ex) {
			throw new MigrationException(Reason.MIGRATION_FAILED, null,
					"Could not read the migrations already applied: " + ex.getMessage(), ex);
		}
		return history;
	}

	/**
	 * Works out Flyway's checksum of each migration, as Flyway writes it in its
	 * history once applied. Only reads the database, which must hold no history,
	 * such as one just cleared.
	 *
	 * @param dataSource {@link DataSource} to a database without history.
	 * @param migrations {@link Migrations}, as written, never as the local stand
	 *                   in runs them.
	 * @return Checksum by version.
	 * @throws MigrationException If they could not be worked out.
	 */
	public static Map<String, Integer> checksums(DataSource dataSource, Migrations migrations)
			throws MigrationException {
		Map<String, Integer> checksums = new java.util.TreeMap<>();
		try {
			for (MigrationInfo info : flyway(dataSource, migrations).info().all()) {
				if (info.getVersion() != null) {
					checksums.put(info.getVersion().getVersion(), info.getChecksum());
				}
			}
		} catch (FlywayException ex) {
			throw new MigrationException(Reason.MIGRATION_FAILED, null,
					"The migrations could not be read: " + ex.getMessage(), ex);
		}
		return checksums;
	}

	/**
	 * Obtains the version of a migration from its file name, as Flyway writes
	 * it, such as <code>3</code> for <code>V3__add_price.sql</code>.
	 *
	 * @param file File name of the migration.
	 * @return Version.
	 */
	public static String version(String file) {
		String name = fileName(file);
		int end = name.indexOf("__");
		return MigrationVersion.fromVersion(name.substring(1, (end < 0) ? name.length() : end)).getVersion();
	}

	/**
	 * Indicates whether Flyway's history table is in the database.
	 */
	private static boolean isHistory(Connection connection) throws Exception {
		try (PreparedStatement exists = connection.prepareStatement(
				"SELECT 1 FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = ?")) {
			exists.setString(1, HISTORY_TABLE);
			try (ResultSet found = exists.executeQuery()) {
				return found.next();
			}
		}
	}

	/**
	 * Applies the migrations.
	 *
	 * @param dataSource {@link DataSource} to the database.
	 * @param migrations {@link Migrations}, as the database runs them.
	 * @param progress   Told each step, in plain words.
	 * @return Each migration applied, in order.
	 * @throws MigrationException If the migrations could not be applied.
	 */
	public static List<Applied> migrate(DataSource dataSource, Migrations migrations, Consumer<String> progress)
			throws MigrationException {

		// Configure Flyway, from the migrations given, never scanning
		Flyway flyway = flyway(dataSource, migrations);

		// Remove the rows of migrations that failed, as DSQL rolled each back whole
		int removed = removeFailed(dataSource);
		if (removed > 0) {
			progress.accept("Trying again the migration that failed before");
		}

		// Check what is applied matches the migrations
		ValidateResult validated;
		try {
			validated = flyway.validateWithResult();
		} catch (FlywayException ex) {
			throw new MigrationException(Reason.MIGRATION_FAILED, null,
					"The migrations could not be checked: " + ex.getMessage(), ex);
		}
		if (!validated.validationSuccessful) {
			for (ValidateOutput invalid : validated.invalidMigrations) {
				throw invalid(invalid);
			}
			throw new MigrationException(Reason.MIGRATION_FAILED, null, "The migrations could not be checked: "
					+ ((validated.errorDetails != null) ? validated.errorDetails.errorMessage : "no reason given"),
					null);
		}

		// Apply the migrations
		MigrateResult result;
		try {
			result = flyway.migrate();
		} catch (FlywayException ex) {
			throw new MigrationException(Reason.MIGRATION_FAILED, null, "A migration failed: " + ex.getMessage(), ex);
		}
		List<Applied> applied = new ArrayList<>();
		for (MigrateOutput output : result.migrations) {
			String file = fileName(output.filepath);
			applied.add(new Applied(output.version, output.description, file));
			progress.accept("Applied migration " + file);
		}
		if (applied.isEmpty()) {
			progress.accept("The database is up to date");
		}
		return applied;
	}

	/**
	 * Removes the rows of migrations that failed from Flyway's history.
	 *
	 * @param dataSource {@link DataSource}.
	 * @return Rows removed.
	 */
	private static int removeFailed(DataSource dataSource) throws MigrationException {
		try (Connection connection = dataSource.getConnection()) {
			if (!isHistory(connection)) {
				return 0; // nothing applied yet
			}
			try (PreparedStatement remove = connection
					.prepareStatement("DELETE FROM " + HISTORY_TABLE + " WHERE success = false")) {
				return remove.executeUpdate();
			}
		} catch (Exception ex) {
			throw new MigrationException(Reason.MIGRATION_FAILED, null,
					"Could not read the migrations already applied: " + ex.getMessage(), ex);
		}
	}

	/**
	 * Creates the {@link MigrationException} for a migration found invalid.
	 */
	private static MigrationException invalid(ValidateOutput invalid) {
		String file = (invalid.filepath != null) && !invalid.filepath.isBlank() ? fileName(invalid.filepath) : null;
		String migration = (file != null) ? file : "version " + invalid.version + " " + invalid.description;
		ErrorCode code = (invalid.errorDetails != null) ? invalid.errorDetails.errorCode : null;
		if ((code == CoreErrorCode.CHECKSUM_MISMATCH) || (code == CoreErrorCode.DESCRIPTION_MISMATCH)
				|| (code == CoreErrorCode.TYPE_MISMATCH)) {
			return new MigrationException(Reason.MIGRATION_CHANGED, file, "Migration " + migration
					+ " differs from what was applied. Put it back as it was, and make the change in a new migration",
					null);
		} else if (code == CoreErrorCode.APPLIED_VERSIONED_MIGRATION_NOT_RESOLVED) {
			return new MigrationException(Reason.MIGRATION_MISSING, null, "The database has migration " + migration
					+ " applied, but there is no file for it. Put it back as it was", null);
		} else if (code == CoreErrorCode.RESOLVED_VERSIONED_MIGRATION_NOT_APPLIED) {
			return new MigrationException(Reason.MIGRATION_OUT_OF_ORDER, file, "Migration " + migration
					+ " is older than one already applied, so would never be applied. Give it the next version", null);
		}
		return new MigrationException(Reason.MIGRATION_FAILED, file, "Migration " + migration + " is not valid: "
				+ ((invalid.errorDetails != null) ? invalid.errorDetails.errorMessage : "no reason given"), null);
	}

	/**
	 * Obtains the file name of a path.
	 */
	private static String fileName(String path) {
		if (path == null) {
			return null;
		}
		int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
		return path.substring(slash + 1);
	}

	/**
	 * Gives Flyway the {@link Migrations}, rather than it scanning.
	 */
	private static class Provider implements ResourceProvider {

		private final Migrations migrations;

		private Provider(Migrations migrations) {
			this.migrations = migrations;
		}

		@Override
		public LoadableResource getResource(String name) {
			String file = fileName(name);
			String script = this.migrations.getScripts().get(file);
			return (script != null) ? new Script(file, script) : null;
		}

		@Override
		public Collection<LoadableResource> getResources(String prefix, String[] suffixes) {
			List<LoadableResource> resources = new ArrayList<>();
			for (Map.Entry<String, String> entry : this.migrations.getScripts().entrySet()) {
				String file = entry.getKey();
				if (file.startsWith(prefix) && Arrays.stream(suffixes).anyMatch(file::endsWith)) {
					resources.add(new Script(file, entry.getValue()));
				}
			}
			return resources;
		}
	}

	/**
	 * A migration, held in memory.
	 */
	private static class Script extends LoadableResource {

		private final String file;

		private final String script;

		private Script(String file, String script) {
			this.file = file;
			this.script = script;
		}

		@Override
		public Reader read() {
			return new StringReader(this.script);
		}

		@Override
		public String getAbsolutePath() {
			return Migrations.LOCATION + "/" + this.file;
		}

		@Override
		public String getAbsolutePathOnDisk() {
			return this.getAbsolutePath();
		}

		@Override
		public String getFilename() {
			return this.file;
		}

		@Override
		public String getRelativePath() {
			return this.file;
		}
	}

	/**
	 * All access via static methods.
	 */
	private DatabaseMigration() {
	}

}
