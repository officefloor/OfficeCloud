package net.officefloor.cloud.database;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import net.officefloor.cloud.database.MigrationException.Reason;

/**
 * <p>
 * The database's migrations: each file of <code>db/migration</code> on the
 * application's class path, by its name.
 * <p>
 * Each is a versioned migration, <code>V&lt;number&gt;__&lt;what&gt;.sql</code>,
 * holding one change, as DSQL applies each whole or not at all. Read whole, so
 * they can be saved as data in the deployment, and applied there from it.
 *
 * @author Daniel Sagenschneider
 */
public final class Migrations {

	/**
	 * Folder of the migrations on the class path.
	 */
	public static final String LOCATION = "db/migration";

	/**
	 * Name of a versioned migration, as OfficeBuild's checker allows.
	 */
	private static final Pattern VERSIONED = Pattern.compile("V[0-9]+(\\.[0-9]+)*__[^.].*\\.sql");

	/**
	 * Comments and quoted text, so a word in them is not taken as a statement.
	 */
	private static final Pattern COMMENTS_AND_QUOTES = Pattern
			.compile("--[^\\n]*|/\\*[\\s\\S]*?\\*/|'(?:[^']|'')*'|\"(?:[^\"]|\"\")*\"|\\$\\$[\\s\\S]*?\\$\\$");

	/**
	 * A statement starting or ending a transaction.
	 */
	private static final Pattern TRANSACTION = Pattern.compile(
			"^((BEGIN|COMMIT|ROLLBACK|START\\s+TRANSACTION|SAVEPOINT|PREPARE\\s+TRANSACTION)\\b|(END|ABORT)(\\s+(TRANSACTION|WORK))?\\s*$)",
			Pattern.CASE_INSENSITIVE);

	/**
	 * A statement changing the schema.
	 */
	private static final Pattern SCHEMA_CHANGE = Pattern.compile("^(CREATE|ALTER|DROP|TRUNCATE|COMMENT|GRANT|REVOKE)\\b",
			Pattern.CASE_INSENSITIVE);

	/**
	 * A statement reading or changing data.
	 */
	private static final Pattern DATA_CHANGE = Pattern.compile("^(INSERT|UPDATE|DELETE|MERGE|COPY|SELECT|WITH)\\b",
			Pattern.CASE_INSENSITIVE);

	/**
	 * Making an index, with <code>ASYNC</code> in group 2 when given.
	 */
	private static final Pattern CREATE_INDEX = Pattern.compile("^CREATE\\s+(UNIQUE\\s+)?INDEX\\b(\\s+ASYNC\\b)?",
			Pattern.CASE_INSENSITIVE);

	/**
	 * No migrations.
	 */
	public static final Migrations NONE = new Migrations(Map.of());

	/**
	 * Reads the migrations from the class path.
	 *
	 * @param classLoader {@link ClassLoader}.
	 * @return {@link Migrations}.
	 * @throws MigrationException If a file is not a versioned migration, or two
	 *                            share a name.
	 * @throws IOException        If fails to read.
	 */
	public static Migrations read(ClassLoader classLoader) throws MigrationException, IOException {
		Map<String, String> scripts = new TreeMap<>();
		Enumeration<URL> folders = classLoader.getResources(LOCATION);
		while (folders.hasMoreElements()) {
			URL folder = folders.nextElement();
			if ("file".equals(folder.getProtocol())) {
				Path path;
				try {
					path = Path.of(folder.toURI());
				} catch (Exception ex) {
					throw new IOException("Could not read migrations at " + folder, ex);
				}
				try (Stream<Path> files = Files.walk(path)) {
					for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
						add(scripts, file.getFileName().toString(), Files.readString(file, StandardCharsets.UTF_8));
					}
				}
			} else {
				URLConnection connection = folder.openConnection();
				if (!(connection instanceof JarURLConnection)) {
					throw new IOException("Could not read migrations at " + folder);
				}
				JarURLConnection jarConnection = (JarURLConnection) connection;
				jarConnection.setUseCaches(false);
				String prefix = jarConnection.getEntryName() + "/";
				try (JarFile jar = jarConnection.getJarFile()) {
					for (JarEntry entry : Collections.list(jar.entries())) {
						if (entry.isDirectory() || !entry.getName().startsWith(prefix)) {
							continue;
						}
						try (InputStream content = jar.getInputStream(entry)) {
							String name = entry.getName().substring(entry.getName().lastIndexOf('/') + 1);
							add(scripts, name, new String(content.readAllBytes(), StandardCharsets.UTF_8));
						}
					}
				}
			}
		}
		return new Migrations(scripts);
	}

	/**
	 * Adds a migration, checking it is of the one kind allowed.
	 */
	private static void add(Map<String, String> scripts, String name, String script) throws MigrationException {
		if (!VERSIONED.matcher(name).matches()) {
			throw new MigrationException(Reason.MIGRATION_REFUSED, name, "Migration " + name
					+ " is not a versioned migration. Name each V<number>__<what>.sql, and remove any other file from "
					+ LOCATION, null);
		}
		if (scripts.put(name, script) != null) {
			throw new MigrationException(Reason.MIGRATION_REFUSED, name,
					"Two migrations are named " + name + ". Give each its own name", null);
		}
	}

	/**
	 * Loads the migrations saved by {@link #save()}.
	 *
	 * @param saved Saved migrations.
	 * @return {@link Migrations}.
	 * @throws MigrationException If a migration is not a versioned migration.
	 */
	public static Migrations load(Map<String, Object> saved) throws MigrationException {
		Map<String, String> scripts = new TreeMap<>();
		for (Map.Entry<String, Object> entry : saved.entrySet()) {
			add(scripts, entry.getKey(), String.valueOf(entry.getValue()));
		}
		return new Migrations(scripts);
	}

	/**
	 * Migrations by name.
	 */
	private final Map<String, String> scripts;

	/**
	 * Instantiate.
	 *
	 * @param scripts Migrations by name.
	 */
	private Migrations(Map<String, String> scripts) {
		this.scripts = Collections.unmodifiableMap(new TreeMap<>(scripts));
	}

	/**
	 * Indicates whether there are no migrations.
	 *
	 * @return <code>true</code> if none.
	 */
	public boolean isEmpty() {
		return this.scripts.isEmpty();
	}

	/**
	 * Obtains the migrations by name.
	 *
	 * @return Migrations by name.
	 */
	public Map<String, String> getScripts() {
		return this.scripts;
	}

	/**
	 * Saves the migrations as data, by name.
	 *
	 * @return Saved migrations.
	 */
	public Map<String, Object> save() {
		return new TreeMap<>(this.scripts);
	}

	/**
	 * <p>
	 * Obtains the migrations as the PostgreSQL standing in for DSQL runs them,
	 * refusing what DSQL refuses, as PostgreSQL accepts more.
	 * <p>
	 * Each migration holds one change to the schema, or only changes to data,
	 * starts or ends no transaction of its own, and makes an index only with
	 * <code>CREATE INDEX ASYNC</code>. PostgreSQL can not read
	 * <code>ASYNC</code>, so it is taken out, making the index at once.
	 *
	 * @return {@link Migrations} for the PostgreSQL standing in for DSQL.
	 * @throws MigrationException If a migration does what DSQL refuses.
	 */
	public Migrations forLocalStandIn() throws MigrationException {
		Map<String, String> local = new TreeMap<>();
		for (Map.Entry<String, String> entry : this.scripts.entrySet()) {
			local.put(entry.getKey(), forLocalStandIn(entry.getKey(), entry.getValue()));
		}
		return new Migrations(local);
	}

	/**
	 * Obtains the migration as the PostgreSQL standing in for DSQL runs it.
	 */
	private static String forLocalStandIn(String name, String script) throws MigrationException {

		// Blank the comments and quoted text, keeping each position
		StringBuilder blanked = new StringBuilder(script);
		Matcher quoted = COMMENTS_AND_QUOTES.matcher(script);
		while (quoted.find()) {
			for (int i = quoted.start(); i < quoted.end(); i++) {
				if (blanked.charAt(i) != '\n') {
					blanked.setCharAt(i, ' ');
				}
			}
		}

		// Check each statement, noting where ASYNC is to be taken out
		int schemaChanges = 0;
		int dataChanges = 0;
		List<int[]> asyncs = new ArrayList<>();
		int start = 0;
		String text = blanked.toString();
		while (start < text.length()) {
			int end = text.indexOf(';', start);
			if (end < 0) {
				end = text.length();
			}
			String statement = text.substring(start, end);
			String trimmed = statement.strip();
			int offset = start + statement.indexOf(trimmed);
			if (!trimmed.isEmpty()) {
				int line = 1 + (int) text.substring(0, offset).chars().filter((c) -> c == '\n').count();
				if (TRANSACTION.matcher(trimmed).find()) {
					throw refused(name, line,
							"starts or ends a transaction, as Flyway runs each as one. Put each change in a migration of its own");
				}
				if (SCHEMA_CHANGE.matcher(trimmed).find()) {
					schemaChanges++;
					Matcher index = CREATE_INDEX.matcher(trimmed);
					if (index.find()) {
						if (index.group(2) == null) {
							throw refused(name, line, "makes an index without ASYNC, which DSQL refuses."
									+ " Make it with CREATE INDEX ASYNC");
						}
						asyncs.add(new int[] { offset + index.start(2), offset + index.end(2) });
					}
				} else if (DATA_CHANGE.matcher(trimmed).find()) {
					dataChanges++;
				}
				if (schemaChanges > 1) {
					throw refused(name, line, "holds more than one change to the schema, which DSQL refuses."
							+ " Put each change in a migration of its own");
				}
				if ((schemaChanges > 0) && (dataChanges > 0)) {
					throw refused(name, line, "changes the schema and the data together, which DSQL refuses."
							+ " Put the change to the data in a migration of its own");
				}
			}
			start = end + 1;
		}

		// Take out ASYNC, last first so positions still hold
		StringBuilder local = new StringBuilder(script);
		for (int i = asyncs.size() - 1; i >= 0; i--) {
			local.delete(asyncs.get(i)[0], asyncs.get(i)[1]);
		}
		return local.toString();
	}

	/**
	 * Indicates whether SQL changes only data, as seed data must, the schema
	 * coming only from the migrations.
	 *
	 * @param script SQL.
	 * @return Line of the first statement that is not a change to data, or
	 *         <code>0</code> if all are.
	 */
	static int firstNotData(String script) {
		StringBuilder blanked = new StringBuilder(script);
		Matcher quoted = COMMENTS_AND_QUOTES.matcher(script);
		while (quoted.find()) {
			for (int i = quoted.start(); i < quoted.end(); i++) {
				if (blanked.charAt(i) != '\n') {
					blanked.setCharAt(i, ' ');
				}
			}
		}
		String text = blanked.toString();
		int start = 0;
		while (start < text.length()) {
			int end = text.indexOf(';', start);
			if (end < 0) {
				end = text.length();
			}
			String statement = text.substring(start, end);
			String trimmed = statement.strip();
			if (!trimmed.isEmpty() && !DATA_CHANGE.matcher(trimmed).find()) {
				int offset = start + statement.indexOf(trimmed);
				return 1 + (int) text.substring(0, offset).chars().filter((c) -> c == '\n').count();
			}
			start = end + 1;
		}
		return 0;
	}

	/**
	 * Creates the {@link MigrationException} for a migration DSQL refuses.
	 */
	private static MigrationException refused(String name, int line, String what) {
		return new MigrationException(Reason.MIGRATION_REFUSED, name,
				"Migration " + name + " on line " + line + " " + what, null);
	}

}
