package net.officefloor.cloud.database.test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports.Binding;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.database.DatabaseConnect;
import net.officefloor.cloud.database.DsqlDeployment;
import net.officefloor.cloud.database.DatabaseDataSourceManagedObjectSource;
import net.officefloor.cloud.database.DsqlDataSource;
import net.officefloor.compile.properties.PropertyConfigurable;
import net.officefloor.docker.test.DockerContainerInstance;
import net.officefloor.docker.test.OfficeFloorDockerUtil;

/**
 * <p>
 * {@link Extension} providing a local database for
 * {@link DatabaseDataSourceManagedObjectSource}.
 * <p>
 * The connection path is the same as on AWS: the AWS SDK makes a DSQL token
 * from AWS Emulator's keys, and JDBC connects with it. The database itself is
 * PostgreSQL 16 in Docker, as AWS Emulator's DSQL cannot yet run the SQL JPA
 * sends. It accepts any token, and is reachable from this machine only.
 *
 * <pre>
 * &#64;RegisterExtension
 * &#64;Order(1)
 * static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();
 *
 * &#64;RegisterExtension
 * &#64;Order(2)
 * static final LocalDatabaseExtension database = new LocalDatabaseExtension(emulator);
 * </pre>
 *
 * Requires <code>officecloud_awsemulator</code> as a test dependency.
 *
 * @author Daniel Sagenschneider
 */
public class LocalDatabaseExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

	/**
	 * Default port. Not 5432, to avoid a PostgreSQL already installed.
	 */
	public static final int DEFAULT_PORT = 5433;

	/**
	 * PostgreSQL image. DSQL is compatible with PostgreSQL 16.
	 */
	public static final String IMAGE_NAME = "postgres";

	/**
	 * PostgreSQL image tag.
	 */
	public static final String TAG_NAME = "16";

	/**
	 * Endpoint of the local database.
	 */
	public static final String ENDPOINT = "127.0.0.1";

	/**
	 * Seconds to wait for the database to be ready.
	 */
	private static final int START_TIMEOUT = 60;

	/**
	 * AWS Emulator, for the keys and Region used to make tokens.
	 */
	private final AbstractAwsEmulatorConnectJunit emulator;

	/**
	 * Port.
	 */
	private final int port;

	/**
	 * Running database.
	 */
	private DockerContainerInstance container;

	/**
	 * Indicates if run for each test.
	 */
	private boolean isEach = true;

	/**
	 * Instantiate on the default port.
	 *
	 * @param emulator AWS Emulator.
	 */
	public LocalDatabaseExtension(AbstractAwsEmulatorConnectJunit emulator) {
		this(emulator, DEFAULT_PORT);
	}

	/**
	 * Instantiate.
	 *
	 * @param emulator AWS Emulator.
	 * @param port     Port for the database.
	 */
	public LocalDatabaseExtension(AbstractAwsEmulatorConnectJunit emulator, int port) {
		this.emulator = emulator;
		this.port = port;
	}

	/**
	 * Obtains the port.
	 *
	 * @return Port.
	 */
	public int getPort() {
		return this.port;
	}

	/**
	 * Configures {@link DatabaseDataSourceManagedObjectSource} for the local
	 * database.
	 *
	 * @param managedObjectSource Configuration of the
	 *                            {@link DatabaseDataSourceManagedObjectSource}.
	 */
	public void configure(PropertyConfigurable managedObjectSource) {
		managedObjectSource.addProperty(DatabaseDataSourceManagedObjectSource.PROPERTY_ENDPOINT, ENDPOINT);
		managedObjectSource.addProperty(DatabaseDataSourceManagedObjectSource.PROPERTY_PORT, String.valueOf(this.port));
		managedObjectSource.addProperty(DatabaseDataSourceManagedObjectSource.PROPERTY_SSL_MODE, "disable");
	}

	/**
	 * Obtains a {@link Connection} to the database, such as to check what a test
	 * stored. Close it after use.
	 *
	 * @return {@link Connection}.
	 * @throws Exception If fails to connect.
	 */
	public Connection getConnection() throws Exception {
		return DriverManager.getConnection("jdbc:postgresql://" + ENDPOINT + ":" + this.port + "/"
				+ DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE, DsqlDataSource.ADMIN_USERNAME, "local");
	}

	/**
	 * Starts the database.
	 *
	 * @throws Exception If fails to start.
	 */
	protected void start() throws Exception {

		// Avoid starting if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		// Start PostgreSQL, reachable from this machine only
		final String containerName = "officecloud-postgres-" + this.port;
		this.container = OfficeFloorDockerUtil.ensureContainerAvailable(containerName, IMAGE_NAME, TAG_NAME,
				(docker, imageName) -> docker.createContainerCmd(imageName).withName(containerName)
						.withEnv("POSTGRES_USER=" + DsqlDataSource.ADMIN_USERNAME,
								"POSTGRES_DB=" + DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE,
								"POSTGRES_HOST_AUTH_METHOD=trust")
						.withExposedPorts(ExposedPort.tcp(5432))
						.withHostConfig(HostConfig.newHostConfig()
								.withPortBindings(new PortBinding(Binding.bindIpAndPort(ENDPOINT, this.port),
										ExposedPort.tcp(5432)))
								.withSecurityOpts(List.of("no-new-privileges"))));

		// Wait for the database to be ready
		this.container.connectToDockerInstance(() -> {
			long endTime = System.currentTimeMillis() + (START_TIMEOUT * 1000L);
			Exception last = null;
			while (System.currentTimeMillis() < endTime) {
				try (Connection connection = this.getConnection()) {
					connection.createStatement().execute("SELECT 1");
					return null;
				} catch (Exception ex) {
					last = ex;
					Thread.sleep(250);
				}
			}
			throw new IllegalStateException("Local database not ready within " + START_TIMEOUT + " seconds", last);
		});

		// Make tokens with the emulator's keys
		DatabaseConnect.setAwsDetails(
				new DatabaseConnect.AwsDetails(this.emulator.getCredentialsProvider(), this.emulator.getRegion()));

		// A managed cluster is still created from the template in the emulator,
		// without deletion protection so the stack can be removed, but connects
		// here, as the emulator's DSQL cannot yet run JPA
		this.emulator.adjust(DsqlDeployment.CLUSTER_TYPE,
				(properties) -> properties.put("DeletionProtectionEnabled", false));
		DatabaseConnect.setTarget(new DatabaseConnect.Target(ENDPOINT, this.port, "disable"));

		// No deploy applies the migrations, so the application applies them
		DatabaseConnect.setLocal(true);
	}

	/**
	 * Removes all in the database, its tables and Flyway's history, so the
	 * migrations are applied again from the start.
	 *
	 * @throws Exception If fails to clear.
	 */
	public void clear() throws Exception {
		try (Connection connection = this.getConnection()) {
			connection.createStatement().execute("DROP SCHEMA public CASCADE");
			connection.createStatement().execute("CREATE SCHEMA public");
		}
	}

	/**
	 * Stops the database.
	 */
	protected void stop() {

		// Avoid stopping if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		try {
			if (this.container != null) {
				this.container.close();
			}
		} finally {
			this.container = null;
			DatabaseConnect.setAwsDetails(null);
			DatabaseConnect.setTarget(null);
			DatabaseConnect.setLocal(false);
		}
	}

	/*
	 * ================== Extension ===================
	 */

	@Override
	public void beforeAll(ExtensionContext context) throws Exception {
		this.start();
		this.isEach = false;
	}

	@Override
	public void beforeEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.start();
		}
	}

	@Override
	public void afterEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.stop();
		}
	}

	@Override
	public void afterAll(ExtensionContext context) throws Exception {
		if (!this.isEach) {
			this.stop();
		}
	}

}
