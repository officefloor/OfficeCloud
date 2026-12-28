package net.officefloor.cloud.database;

import java.util.Locale;

/**
 * <p>
 * The database's migrations could not be applied, with a fixed
 * {@link Reason}.
 * <p>
 * The message says what is wrong, for whoever wrote the migration to correct
 * it. It never holds a secret.
 *
 * @author Daniel Sagenschneider
 */
public class MigrationException extends Exception {

	private static final long serialVersionUID = 1L;

	/**
	 * Why the migrations could not be applied.
	 */
	public static enum Reason {

		/**
		 * A migration failed as it was applied. DSQL rolled it back whole, so the
		 * database is at the migration before it.
		 */
		MIGRATION_FAILED,

		/**
		 * A migration already applied differs from what was applied, so a released
		 * migration was changed rather than followed by another.
		 */
		MIGRATION_CHANGED,

		/**
		 * The database holds a migration with no file, so a released migration was
		 * removed.
		 */
		MIGRATION_MISSING,

		/**
		 * A new migration is older than one already applied, so it would never be
		 * applied.
		 */
		MIGRATION_OUT_OF_ORDER,

		/**
		 * A migration does what DSQL refuses, or is not of the one kind allowed.
		 * Checked before anything is applied.
		 */
		MIGRATION_REFUSED,

		/**
		 * The application's entities do not match the tables, found once the
		 * migrations were applied, so the code is not deployed.
		 */
		SCHEMA_NOT_VALID,

		/**
		 * Part way along the path from the application's version to a release's
		 * migrations, the code that is live no longer matches the tables, so a
		 * table or column it maps would be removed before a release no longer
		 * mapping it is live.
		 */
		SCHEMA_CLEANED_TOO_SOON,

		/**
		 * The tables made along the path from the application's version differ
		 * from those made by all a release's migrations from empty, so the end
		 * hangs on the path taken.
		 */
		SCHEMA_PATH_DIFFERS;

		/**
		 * Obtains the status, as given to tools and the AI.
		 *
		 * @return Status, such as <code>migration_failed</code>.
		 */
		public String getStatus() {
			return this.name().toLowerCase(Locale.ROOT);
		}
	}

	/**
	 * {@link Reason}.
	 */
	private final Reason reason;

	/**
	 * File of the migration, or <code>null</code> if not one migration.
	 */
	private final String migration;

	/**
	 * Instantiate.
	 *
	 * @param reason    {@link Reason}.
	 * @param migration File of the migration, or <code>null</code>.
	 * @param message   What is wrong, in plain words.
	 * @param cause     Cause, or <code>null</code>.
	 */
	public MigrationException(Reason reason, String migration, String message, Throwable cause) {
		super(message, cause);
		this.reason = reason;
		this.migration = migration;
	}

	/**
	 * Obtains the {@link Reason}.
	 *
	 * @return {@link Reason}.
	 */
	public Reason getReason() {
		return this.reason;
	}

	/**
	 * Obtains the file of the migration.
	 *
	 * @return File of the migration, or <code>null</code> if not one migration.
	 */
	public String getMigration() {
		return this.migration;
	}

}
