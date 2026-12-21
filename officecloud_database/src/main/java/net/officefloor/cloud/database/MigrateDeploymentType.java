package net.officefloor.cloud.database;

import java.util.List;
import java.util.Map;

import org.postgresql.PGProperty;
import org.postgresql.ds.PGSimpleDataSource;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.AfterDeploymentType;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.dsql.DsqlClient;
import software.amazon.awssdk.services.dsql.DsqlServiceClientConfiguration;

/**
 * <p>
 * Applies the database's {@link Migrations} to its DSQL cluster, once for each
 * deploy, then checks the application's entities match the tables, as the
 * application does not check them in AWS.
 * <p>
 * The migrations are saved in the work's settings while the application
 * compiles, so the deployer applies them from the deployment alone. On AWS
 * Emulator, whose DSQL can not yet run them, nothing is applied: running
 * locally, the application applies them to the PostgreSQL standing in for DSQL
 * as it starts.
 *
 * @author Daniel Sagenschneider
 */
public class MigrateDeploymentType implements AfterDeploymentType {

	/**
	 * Type of the work.
	 */
	public static final String TYPE = "database-migrate";

	/**
	 * Setting naming the logical name of the cluster.
	 */
	public static final String SETTING_CLUSTER = "cluster";

	/**
	 * Setting naming the database user.
	 */
	public static final String SETTING_USERNAME = "username";

	/**
	 * Setting holding the migrations, by name.
	 */
	public static final String SETTING_MIGRATIONS = "migrations";

	/**
	 * Describes the work.
	 *
	 * @param template   {@link CloudFormationTemplate}.
	 * @param cluster    Logical name of the cluster.
	 * @param username   Database user.
	 * @param migrations {@link Migrations}.
	 */
	public static void describe(CloudFormationTemplate template, String cluster, String username,
			Migrations migrations) {
		template.afterDeployment(CloudFormationTemplate.logicalId("Migrate", cluster), TYPE,
				Map.of(SETTING_CLUSTER, cluster, SETTING_USERNAME, username, SETTING_MIGRATIONS, migrations.save()));
	}

	/**
	 * Applies the migrations, as {@link #run(Map, AfterDeploymentContext)} does,
	 * giving each applied.
	 *
	 * @param settings Settings of the work.
	 * @param context  {@link AfterDeploymentContext}.
	 * @return Each migration applied, in order. Empty on AWS Emulator.
	 * @throws MigrationException If the migrations could not be applied, or the
	 *                            entities do not match the tables.
	 */
	@SuppressWarnings("unchecked")
	public static List<DatabaseMigration.Applied> migrate(Map<String, Object> settings, AfterDeploymentContext context)
			throws MigrationException {
		String cluster = (String) settings.get(SETTING_CLUSTER);
		String username = (String) settings.getOrDefault(SETTING_USERNAME, DsqlDataSource.ADMIN_USERNAME);
		Migrations migrations = Migrations
				.load((Map<String, Object>) settings.getOrDefault(SETTING_MIGRATIONS, Map.of()));
		if (migrations.isEmpty()) {
			return List.of();
		}
		if (context.getEndpoint().isPresent()) {

			// Locally, the PostgreSQL standing in for DSQL, so seed data loads after
			DatabaseConnect.Target local = DatabaseConnect.isLocal() ? DatabaseConnect.getTarget() : null;
			if (local != null) {
				context.progress("Applying the database's migrations");
				return DatabaseMigration.migrate(localDataSource(local), migrations.forLocalStandIn(),
						context::progress);
			}
			context.progress("Leaving the migrations to the application as it starts, as AWS Emulator's DSQL"
					+ " can not yet run them");
			return List.of();
		}

		// Connect to the cluster, as the application does
		DsqlDataSource dataSource = awsDataSource(cluster, username, context);

		// Apply the migrations
		context.progress("Applying the database's migrations");
		List<DatabaseMigration.Applied> applied = DatabaseMigration.migrate(dataSource, migrations,
				context::progress);

		// Check the code matches, before it is deployed, as it does not check in AWS
		try {
			SchemaValidation.validate(dataSource, Thread.currentThread().getContextClassLoader(),
					context::progress);
		} catch (MigrationException ex) {
			throw ex;
		} catch (Exception ex) {
			throw new MigrationException(MigrationException.Reason.SCHEMA_NOT_VALID, null,
					"Could not check the entities match the database: " + ex.getMessage(), ex);
		}
		context.progress("The entities match the database");
		return applied;
	}

	/**
	 * Obtains a {@link javax.sql.DataSource} to the PostgreSQL standing in for
	 * DSQL locally, which accepts any password.
	 *
	 * @param target {@link DatabaseConnect.Target}.
	 * @return {@link javax.sql.DataSource}.
	 */
	/**
	 * Key of the migrations applied, in what {@link #read(Map, AfterDeploymentContext)}
	 * answers: each with its <code>version</code>, <code>script</code> and
	 * <code>checksum</code>.
	 */
	public static final String READ_APPLIED = "applied";

	/**
	 * Key of the logical name of the cluster, in what
	 * {@link #read(Map, AfterDeploymentContext)} answers.
	 */
	public static final String READ_CLUSTER = "cluster";

	/**
	 * Reads the migrations applied to the cluster, from Flyway's history, only
	 * reading, so a release's migrations are checked against what is live.
	 *
	 * @param settings Settings of the work.
	 * @param deployed {@link AfterDeploymentContext} of what is deployed.
	 * @return The cluster and the migrations applied, none when the cluster is
	 *         not yet made, or <code>null</code> on AWS Emulator, whose DSQL
	 *         can not run them.
	 * @throws MigrationException If the history could not be read.
	 */
	public static Map<String, Object> history(Map<String, Object> settings, AfterDeploymentContext deployed)
			throws MigrationException {
		String cluster = (String) settings.get(SETTING_CLUSTER);
		String username = (String) settings.getOrDefault(SETTING_USERNAME, DsqlDataSource.ADMIN_USERNAME);
		List<DatabaseMigration.History> history;
		if (deployed.getEndpoint().isPresent()) {
			DatabaseConnect.Target local = DatabaseConnect.isLocal() ? DatabaseConnect.getTarget() : null;
			if (local == null) {
				return null;
			}
			history = DatabaseMigration.history(localDataSource(local));
		} else {
			try {
				deployed.getSetting(DsqlDeployment.clusterSetting(cluster));
			} catch (IllegalStateException ex) {
				history = List.of(); // cluster added in this release, so nothing applied yet
				return answer(cluster, history);
			}
			history = DatabaseMigration.history(awsDataSource(cluster, username, deployed));
		}
		return answer(cluster, history);
	}

	/**
	 * Answers the cluster and its migrations applied, as data.
	 */
	private static Map<String, Object> answer(String cluster, List<DatabaseMigration.History> history) {
		List<Object> applied = new java.util.ArrayList<>();
		for (DatabaseMigration.History each : history) {
			Map<String, Object> migration = new java.util.LinkedHashMap<>();
			migration.put("version", each.version());
			migration.put("script", each.script());
			if (each.checksum() != null) {
				migration.put("checksum", each.checksum());
			}
			applied.add(migration);
		}
		Map<String, Object> answer = new java.util.LinkedHashMap<>();
		answer.put(READ_CLUSTER, cluster);
		answer.put(READ_APPLIED, applied);
		return answer;
	}

	/**
	 * Obtains the {@link DsqlDataSource} to the cluster in AWS, as the
	 * application connects.
	 */
	private static DsqlDataSource awsDataSource(String cluster, String username, AfterDeploymentContext context) {
		String identifier = context.getSetting(DsqlDeployment.clusterSetting(cluster));
		DsqlServiceClientConfiguration aws;
		try (DsqlClient dsql = context
				.configure(DsqlClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder())).build()) {
			aws = dsql.serviceClientConfiguration();
		}
		String endpoint = DatabaseConnect.getAwsEndpoint(identifier, aws.region());
		PGSimpleDataSource postgres = new PGSimpleDataSource();
		postgres.setServerNames(new String[] { endpoint });
		postgres.setPortNumbers(new int[] { DatabaseDataSourceManagedObjectSource.DEFAULT_PORT });
		postgres.setDatabaseName(DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE);
		postgres.setProperty(PGProperty.SSL_MODE, DatabaseDataSourceManagedObjectSource.DEFAULT_SSL_MODE);
		postgres.setProperty(PGProperty.SSL_FACTORY, "org.postgresql.ssl.DefaultJavaSSLFactory");
		postgres.setApplicationName("OfficeCloud");
		return new DsqlDataSource(postgres, endpoint, username, aws.credentialsProvider(), aws.region());
	}

	/**
	 * Obtains a {@link javax.sql.DataSource} to the cluster deployed: on AWS
	 * Emulator the PostgreSQL standing in for it, otherwise the cluster in AWS.
	 *
	 * @param cluster  Logical name of the cluster.
	 * @param deployed {@link AfterDeploymentContext} of what is deployed.
	 * @return {@link javax.sql.DataSource}.
	 * @throws IllegalStateException If on AWS Emulator with no PostgreSQL
	 *                               standing in for the cluster.
	 */
	static javax.sql.DataSource deployedDataSource(String cluster, AfterDeploymentContext deployed) {
		if (deployed.getEndpoint().isPresent()) {
			DatabaseConnect.Target local = DatabaseConnect.isLocal() ? DatabaseConnect.getTarget() : null;
			if (local == null) {
				throw new IllegalStateException("No PostgreSQL stands in for the database " + cluster);
			}
			return localDataSource(local);
		}
		return awsDataSource(cluster, DsqlDataSource.ADMIN_USERNAME, deployed);
	}

	static javax.sql.DataSource localDataSource(DatabaseConnect.Target target) {
		PGSimpleDataSource postgres = new PGSimpleDataSource();
		postgres.setServerNames(new String[] { target.getHost() });
		postgres.setPortNumbers(new int[] { target.getPort() });
		postgres.setDatabaseName(DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE);
		postgres.setProperty(PGProperty.SSL_MODE, target.getSslMode());
		postgres.setUser(DsqlDataSource.ADMIN_USERNAME);
		postgres.setPassword("local");
		postgres.setApplicationName("OfficeCloud");
		return postgres;
	}

	/*
	 * ===================== AfterDeploymentType =====================
	 */

	@Override
	public String getType() {
		return TYPE;
	}

	/**
	 * Migrates before the stacks once the cluster exists, so a stack that fails
	 * leaves the code that is live running on a schema it ignores the additions
	 * of. On the first deploy the stack makes the cluster, so it migrates just
	 * after, before anyone uses the application.
	 */
	@Override
	public boolean isBeforeStacks(Map<String, Object> settings, AfterDeploymentContext deployed) {
		if (deployed.getEndpoint().isPresent()) {
			return false; // nothing applied on AWS Emulator
		}
		try {
			deployed.getSetting(DsqlDeployment.clusterSetting((String) settings.get(SETTING_CLUSTER)));
			return true;
		} catch (IllegalStateException ex) {
			return false; // cluster added in this deploy
		}
	}

	@Override
	public Map<String, Object> read(Map<String, Object> settings, AfterDeploymentContext deployed) throws Exception {
		return history(settings, deployed);
	}

	@Override
	public void run(Map<String, Object> settings, AfterDeploymentContext context) throws Exception {
		migrate(settings, context);
	}

}
