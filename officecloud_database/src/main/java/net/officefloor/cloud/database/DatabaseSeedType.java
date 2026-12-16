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
