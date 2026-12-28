package net.officefloor.cloud.database.test;

import java.sql.Connection;
import java.time.Duration;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.database.DatabaseConnect;
import net.officefloor.cloud.database.DatabaseDataSourceManagedObjectSource;
import net.officefloor.cloud.database.DsqlDeployment;
import net.officefloor.cloud.database.local.LocalDatabase;
import net.officefloor.compile.properties.PropertyConfigurable;

/**
 * <p>
 * {@link Extension} providing a local database for
 * {@link DatabaseDataSourceManagedObjectSource}.
 * <p>
 * The connection path is the same as on AWS: the AWS SDK makes a DSQL token
 * from AWS Emulator's keys, and JDBC connects with it. The database itself is
 * the {@link LocalDatabase}, PostgreSQL 16 installed or in Docker, as AWS
 * Emulator's DSQL cannot yet run the SQL JPA sends. It accepts any token, and
 * is reachable from this machine only.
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
	 * Endpoint of the local database.
	 */
	public static final String ENDPOINT = LocalDatabase.HOST;

	/**
	 * Longest to wait for the database to be ready.
	 */
	private static final Duration START_TIMEOUT = Duration.ofSeconds(60);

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
	private LocalDatabase database;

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
		return this.database.getConnection();
	}

	/**
	 * Removes all in the database, its tables and Flyway's history, so the
	 * migrations are applied again from the start.
	 *
	 * @throws Exception If fails to clear.
	 */
	public void clear() throws Exception {
		this.database.clear();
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

		// Start afresh, so nothing left by another run decides what is tried
		LocalDatabase.stop(this.port);
		this.database = LocalDatabase.ensureRunning(LocalDatabase.getConfiguredMode(), this.port, START_TIMEOUT,
				System.out::println);

		// Make tokens with the emulator's keys
		DatabaseConnect.setAwsDetails(
				new DatabaseConnect.AwsDetails(this.emulator.getCredentialsProvider(), this.emulator.getRegion()));

		// A managed cluster is still created from the template in the emulator,
		// without deletion protection so the stack can be removed, but connects
		// here, as the emulator's DSQL cannot yet run JPA
		this.emulator.adjust(DsqlDeployment.CLUSTER_TYPE,
				(properties) -> properties.put("DeletionProtectionEnabled", false));
		DatabaseConnect.setTarget(this.database.getTarget());

		// No deploy applies the migrations, so the application applies them
		DatabaseConnect.setLocal(true);
	}

	/**
	 * Stops the database.
	 *
	 * @throws Exception If fails to stop.
	 */
	protected void stop() throws Exception {

		// Avoid stopping if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		try {
			LocalDatabase.stop(this.port);
		} finally {
			this.database = null;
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
