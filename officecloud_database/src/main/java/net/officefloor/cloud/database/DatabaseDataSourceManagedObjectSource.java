package net.officefloor.cloud.database;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.postgresql.PGProperty;
import org.postgresql.ds.PGSimpleDataSource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.ManagedObjectExecuteContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectService;
import net.officefloor.frame.api.managedobject.source.ManagedObjectServiceContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSourceContext;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import software.amazon.awssdk.regions.Region;

/**
 * <p>
 * {@link ManagedObjectSource} providing a pooled {@link DataSource} to Aurora
 * DSQL.
 * <p>
 * Each connection signs in with an IAM token made by the AWS SDK. Use with
 * OfficeFloor's <code>HibernateJpaManagedObjectSource</code>, with
 * <code>persistence.dependency</code> set to <code>datasource</code>.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseDataSourceManagedObjectSource extends AbstractManagedObjectSource<None, None>
		implements ManagedObject {

	/**
	 * Property for the cluster endpoint, such as
	 * <code>abc123.dsql.us-east-1.on.aws</code>.
	 */
	public static final String PROPERTY_ENDPOINT = "endpoint";

	/**
	 * Property for the port.
	 */
	public static final String PROPERTY_PORT = "port";

	/**
	 * Default port.
	 */
	public static final int DEFAULT_PORT = 5432;

	/**
	 * Property for the AWS Region. Defaults to the standard AWS Region chain.
	 */
	public static final String PROPERTY_REGION = "region";

	/**
	 * Property for the database user.
	 */
	public static final String PROPERTY_USERNAME = "username";

	/**
	 * Property for the database name.
	 */
	public static final String PROPERTY_DATABASE = "database";

	/**
	 * Default database name. DSQL has a single database.
	 */
	public static final String DEFAULT_DATABASE = "postgres";

	/**
	 * Property for the TLS mode: <code>verify-full</code>, <code>require</code> or
	 * <code>disable</code>.
	 */
	public static final String PROPERTY_SSL_MODE = "ssl.mode";

	/**
	 * Default TLS mode. Checks the server certificate with the JVM trust store.
	 */
	public static final String DEFAULT_SSL_MODE = "verify-full";

	/**
	 * Property for the most connections in the pool.
	 */
	public static final String PROPERTY_POOL_SIZE = "pool.size";

	/**
	 * Default pool size. Small, as each Lambda instance serves one request at a
	 * time.
	 */
	public static final int DEFAULT_POOL_SIZE = 2;

	/**
	 * Property for the logical name of the DSQL cluster this application manages,
	 * when no {@link #PROPERTY_ENDPOINT} is given. Applications naming the same
	 * cluster share it.
	 */
	public static final String PROPERTY_CLUSTER = "cluster";

	/**
	 * Default logical name of the cluster.
	 */
	public static final String DEFAULT_CLUSTER = "database";

	private String endpoint;

	private int port;

	private String cluster;

	private Region region;

	private String username;

	private String database;

	private String sslMode;

	private int poolSize;

	private DatabaseConnect.AwsDetails aws;

	private DatabaseConnect.Target target;

	private AwsDeployment deployment;

	/**
	 * Whether the database is the PostgreSQL standing in for DSQL locally.
	 */
	private boolean isLocal;

	/**
	 * {@link Migrations}.
	 */
	private Migrations migrations = Migrations.NONE;

	/**
	 * Longest life of a connection. DSQL ends a connection after one hour.
	 */
	private static final Duration MAX_CONNECTION_LIFE = Duration.ofMinutes(50);

	/**
	 * Pooled {@link DataSource}.
	 */
	private HikariDataSource dataSource;

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties: the cluster is managed unless an endpoint is named
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		ManagedObjectSourceContext<None> mosContext = context.getManagedObjectSourceContext();

		// Obtain the configuration
		this.endpoint = mosContext.getProperty(PROPERTY_ENDPOINT, null);
		this.port = Integer.parseInt(mosContext.getProperty(PROPERTY_PORT, String.valueOf(DEFAULT_PORT)));
		String regionName = mosContext.getProperty(PROPERTY_REGION, null);
		this.region = (regionName != null) ? Region.of(regionName) : null;
		this.username = mosContext.getProperty(PROPERTY_USERNAME, DsqlDataSource.ADMIN_USERNAME);
		this.database = mosContext.getProperty(PROPERTY_DATABASE, DEFAULT_DATABASE);
		this.sslMode = mosContext.getProperty(PROPERTY_SSL_MODE, DEFAULT_SSL_MODE);
		this.poolSize = Integer.parseInt(mosContext.getProperty(PROPERTY_POOL_SIZE, String.valueOf(DEFAULT_POOL_SIZE)));

		// Capture the connection details (start may be on another thread), but
		// never while only describing, which must not need AWS
		this.deployment = AwsDeployment.getCurrent().orElse(null);
		boolean isOnlyDescribing = (this.deployment != null) && this.deployment.isOnlyCollecting();
		this.aws = isOnlyDescribing ? null : DatabaseConnect.getAwsDetails(this.region);
		this.target = DatabaseConnect.getTarget();
		this.isLocal = DatabaseConnect.isLocal();

		// The migrations, read now so one of the wrong kind fails as it compiles
		this.migrations = Migrations.read(mosContext.getClassLoader());

		// Managed cluster, described for the deployment (no side effects), with
		// its migrations applied once for each deploy
		if (this.endpoint == null) {
			this.cluster = mosContext.getProperty(PROPERTY_CLUSTER, DEFAULT_CLUSTER);
			if (this.deployment != null) {
				DsqlDeployment.describe(this.deployment.getTemplate(), this.cluster, this.username);
				if (!this.migrations.isEmpty()) {
					MigrateDeploymentType.describe(this.deployment.getTemplate(), this.cluster, this.username,
							this.migrations);
				}
				DatabaseSeedType.describe(this.deployment.getTemplate(), this.cluster);
			}
		}

		// Load the meta-data
		context.setObjectClass(DataSource.class);
	}

	/**
	 * Creates the pool configuration.
	 *
	 * @param host    Host of the cluster.
	 * @param port    Port.
	 * @param sslMode PostgreSQL SSL mode.
	 * @return {@link HikariConfig}.
	 */
	private HikariConfig poolConfig(String host, int port, String sslMode) {

		// Configure PostgreSQL connection
		PGSimpleDataSource postgres = new PGSimpleDataSource();
		postgres.setServerNames(new String[] { host });
		postgres.setPortNumbers(new int[] { port });
		postgres.setDatabaseName(this.database);
		postgres.setProperty(PGProperty.SSL_MODE, sslMode);
		if ("verify-full".equals(sslMode) || "verify-ca".equals(sslMode)) {
			postgres.setProperty(PGProperty.SSL_FACTORY, "org.postgresql.ssl.DefaultJavaSSLFactory");
		}
		postgres.setApplicationName("OfficeCloud");

		// Configure the pool
		HikariConfig config = new HikariConfig();
		config.setPoolName("OfficeCloud-" + host);
		config.setDataSource(
				new DsqlDataSource(postgres, host, this.username, this.aws.getCredentialsProvider(), this.aws.getRegion()));
		config.setMaximumPoolSize(this.poolSize);
		config.setMinimumIdle(0);
		config.setMaxLifetime(MAX_CONNECTION_LIFE.toMillis());
		if (DatabaseJpaManagedObjectSource.isLambda()) {
			// No connection as it starts, so none is in SnapStart's snapshot
			config.setInitializationFailTimeout(-1);
		}
		return config;
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Where to connect
		HikariConfig config;
		if (this.endpoint != null) {
			config = this.poolConfig(this.endpoint, this.port, this.sslMode);
		} else {

			// Managed cluster: ensure it exists, then read its identifier
			String identifier;
			if (this.deployment != null) {
				this.deployment.ensureDeployed();
				identifier = this.deployment.getSetting(DsqlDeployment.clusterSetting(this.cluster));
			} else {
				identifier = AwsDeployment.environmentSetting(DsqlDeployment.clusterSetting(this.cluster));
			}
			if (this.target != null) {
				config = this.poolConfig(this.target.getHost(), this.target.getPort(), this.target.getSslMode());
			} else if ((this.deployment != null) && this.deployment.getEndpoint().isPresent()) {
				throw new IllegalStateException("Cluster " + identifier + " is in AWS Emulator, whose DSQL cannot yet"
						+ " run JPA. Use LocalDatabaseExtension to connect to a local database.");
			} else {
				config = this.poolConfig(DatabaseConnect.getAwsEndpoint(identifier, this.aws.getRegion()), this.port,
						this.sslMode);
			}
		}

		// Create the pool now, so it is ready for start up functions (such as JPA)
		this.dataSource = new HikariDataSource(config);

		// In Lambda, connect once and close, so SnapStart's snapshot holds the
		// code connecting but no connection, and each copy's first query is quick
		if (DatabaseJpaManagedObjectSource.isLambda()) {
			prime(config.getDataSource(), context.getLogger());
		}

		// Locally, no deploy applies the migrations, so apply them before JPA
		// checks the schema, refusing what DSQL refuses
		if (this.isLocal && !this.migrations.isEmpty()) {
			Logger logger = context.getLogger();
			try {
				DatabaseMigration.migrate(this.dataSource, this.migrations.forLocalStandIn(), logger::info);
			} catch (MigrationException ex) {
				this.dataSource.close();
				this.dataSource = null;
				throw ex;
			}
		}

		// Close the pool on stop
		context.addService(new ManagedObjectService<None>() {

			@Override
			public void startServicing(ManagedObjectServiceContext<None> serviceContext) throws Exception {
				// Already started
			}

			@Override
			public void stopServicing() {
				DatabaseDataSourceManagedObjectSource source = DatabaseDataSourceManagedObjectSource.this;
				if (source.dataSource != null) {
					source.dataSource.close();
				}
				source.dataSource = null;
			}
		});
	}

	/**
	 * Connects once and closes the connection, so the code to connect is loaded
	 * and run before Lambda's SnapStart takes its snapshot. A failure is only
	 * logged, as the first query connects anyway.
	 *
	 * @param dataSource {@link DataSource} making each connection, not the pool,
	 *                   so the connection is closed at once.
	 * @param logger     {@link Logger}.
	 */
	static void prime(DataSource dataSource, Logger logger) {
		try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
			statement.execute("SELECT 1");
		} catch (Exception ex) {
			logger.log(Level.WARNING, "Could not connect to the database before the snapshot: " + ex.getMessage());
		}
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return this;
	}

	/*
	 * ======================= ManagedObject ===========================
	 */

	@Override
	public Object getObject() throws Throwable {
		return this.dataSource;
	}

}
