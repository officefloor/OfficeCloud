package net.officefloor.cloud.database;

import java.time.Duration;

import javax.sql.DataSource;

import org.postgresql.PGProperty;
import org.postgresql.ds.PGSimpleDataSource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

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
	 * Longest life of a connection. DSQL ends a connection after one hour.
	 */
	private static final Duration MAX_CONNECTION_LIFE = Duration.ofMinutes(50);

	/**
	 * {@link HikariConfig}.
	 */
	private HikariConfig poolConfig;

	/**
	 * Pooled {@link DataSource}.
	 */
	private HikariDataSource dataSource;

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		context.addProperty(PROPERTY_ENDPOINT, "Cluster endpoint");
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		ManagedObjectSourceContext<None> mosContext = context.getManagedObjectSourceContext();

		// Obtain the configuration
		String endpoint = mosContext.getProperty(PROPERTY_ENDPOINT);
		int port = Integer.parseInt(mosContext.getProperty(PROPERTY_PORT, String.valueOf(DEFAULT_PORT)));
		String regionName = mosContext.getProperty(PROPERTY_REGION, null);
		String username = mosContext.getProperty(PROPERTY_USERNAME, DsqlDataSource.ADMIN_USERNAME);
		String database = mosContext.getProperty(PROPERTY_DATABASE, DEFAULT_DATABASE);
		String sslMode = mosContext.getProperty(PROPERTY_SSL_MODE, DEFAULT_SSL_MODE);
		int poolSize = Integer.parseInt(mosContext.getProperty(PROPERTY_POOL_SIZE, String.valueOf(DEFAULT_POOL_SIZE)));

		// Obtain the AWS details (captured now, as start may be on another thread)
		DatabaseConnect.AwsDetails aws = DatabaseConnect
				.getAwsDetails(regionName != null ? Region.of(regionName) : null);

		// Configure PostgreSQL connection
		PGSimpleDataSource postgres = new PGSimpleDataSource();
		postgres.setServerNames(new String[] { endpoint });
		postgres.setPortNumbers(new int[] { port });
		postgres.setDatabaseName(database);
		postgres.setProperty(PGProperty.SSL_MODE, sslMode);
		if ("verify-full".equals(sslMode) || "verify-ca".equals(sslMode)) {
			postgres.setProperty(PGProperty.SSL_FACTORY, "org.postgresql.ssl.DefaultJavaSSLFactory");
		}
		postgres.setApplicationName("OfficeCloud");

		// Configure the pool
		this.poolConfig = new HikariConfig();
		this.poolConfig.setPoolName("OfficeCloud-" + endpoint);
		this.poolConfig.setDataSource(
				new DsqlDataSource(postgres, endpoint, username, aws.getCredentialsProvider(), aws.getRegion()));
		this.poolConfig.setMaximumPoolSize(poolSize);
		this.poolConfig.setMinimumIdle(0);
		this.poolConfig.setMaxLifetime(MAX_CONNECTION_LIFE.toMillis());

		// Load the meta-data
		context.setObjectClass(DataSource.class);
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Create the pool now, so it is ready for start up functions (such as JPA)
		this.dataSource = new HikariDataSource(this.poolConfig);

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
