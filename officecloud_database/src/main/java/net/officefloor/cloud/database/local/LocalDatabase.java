package net.officefloor.cloud.database.local;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;

import javax.sql.DataSource;

import org.postgresql.PGProperty;
import org.postgresql.ds.PGSimpleDataSource;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports.Binding;

import net.officefloor.cloud.database.DatabaseConnect;
import net.officefloor.cloud.database.DatabaseDataSourceManagedObjectSource;
import net.officefloor.cloud.database.DsqlDataSource;
import net.officefloor.docker.test.OfficeFloorDockerUtil;

/**
 * <p>
 * The PostgreSQL 16 standing in for DSQL locally, as AWS Emulator's DSQL can
 * not yet run the SQL JPA sends.
 * <p>
 * It is the installed PostgreSQL, as in OfficeAssistant's image, which has no
 * Docker, or PostgreSQL in Docker. It is reachable from this machine only, and
 * accepts any token, signing in as DSQL's administrator. It is kept running
 * once started, as AWS Emulator is, so each run starts quickly.
 *
 * @author Daniel Sagenschneider
 */
public class LocalDatabase {

	/**
	 * Where it is run.
	 */
	public enum Mode {

		/**
		 * The installed PostgreSQL if there is one, otherwise in Docker.
		 */
		AUTO,

		/**
		 * Only the installed PostgreSQL.
		 */
		INSTALLED,

		/**
		 * Only in Docker.
		 */
		DOCKER;

		/**
		 * Obtains the {@link Mode} from its name, case ignored.
		 *
		 * @param name Name, or <code>null</code> for {@link #AUTO}.
		 * @return {@link Mode}.
		 */
		public static Mode of(String name) {
			return ((name == null) || name.isBlank()) ? AUTO : Mode.valueOf(name.trim().toUpperCase(Locale.ROOT));
		}
	}

	/**
	 * System property choosing the {@link Mode}.
	 */
	public static final String MODE_SYSTEM_PROPERTY = "officecloud.database.mode";

	/**
	 * Environment variable choosing the {@link Mode}, when the system property is
	 * not set.
	 */
	public static final String MODE_ENVIRONMENT_VARIABLE = "OFFICECLOUD_DATABASE_MODE";

	/**
	 * Address it is reached at.
	 */
	public static final String HOST = "127.0.0.1";

	/**
	 * PostgreSQL image. DSQL is compatible with PostgreSQL 16.
	 */
	public static final String IMAGE_NAME = "postgres";

	/**
	 * PostgreSQL image tag.
	 */
	public static final String TAG_NAME = "16";

	/**
	 * Where Debian's packages install PostgreSQL 16.
	 */
	private static final Path PACKAGE_INSTALL = Path.of("/usr/lib/postgresql/16/bin");

	/**
	 * Process number no process can have, being above the most any system gives.
	 */
	private static final int NO_PROCESS = Integer.MAX_VALUE;

	/**
	 * Obtains the {@link Mode} chosen by system property or environment
	 * variable.
	 *
	 * @return {@link Mode}.
	 */
	public static Mode getConfiguredMode() {
		String name = System.getProperty(MODE_SYSTEM_PROPERTY);
		return Mode.of((name != null) ? name : System.getenv(MODE_ENVIRONMENT_VARIABLE));
	}

	/**
	 * Finds the folder of the installed PostgreSQL's programs.
	 *
	 * @return Folder holding <code>pg_ctl</code> and <code>initdb</code>, or
	 *         empty if not installed.
	 */
	public static Optional<Path> findInstalled() {
		List<Path> candidates = new ArrayList<>();
		String path = System.getenv("PATH");
		if (path != null) {
			for (String folder : path.split(File.pathSeparator)) {
				if (!folder.isEmpty()) {
					candidates.add(Path.of(folder));
				}
			}
		}
		candidates.add(PACKAGE_INSTALL);
		for (Path folder : candidates) {
			if (Files.isExecutable(folder.resolve("pg_ctl")) && Files.isExecutable(folder.resolve("initdb"))) {
				return Optional.of(folder);
			}
		}
		return Optional.empty();
	}

	/**
	 * Obtains the directory holding the installed PostgreSQL's files for a port.
	 *
	 * @param port Port.
	 * @return Directory.
	 */
	public static Path getDirectory(int port) {
		return Path.of(System.getProperty("user.home"), ".officecloud", "database", String.valueOf(port));
	}

	/**
	 * Obtains the name of the container for a port.
	 *
	 * @param port Port.
	 * @return Name of the container.
	 */
	public static String getContainerName(int port) {
		return "officecloud-postgres-" + port;
	}

	/**
	 * Ensures it is running on the port, starting it if not.
	 *
	 * @param mode     {@link Mode}.
	 * @param port     Port.
	 * @param timeout  Longest to wait for it to answer.
	 * @param progress Receives what is being done.
	 * @return {@link LocalDatabase}.
	 * @throws Exception If fails to start.
	 */
	public static LocalDatabase ensureRunning(Mode mode, int port, Duration timeout, Consumer<String> progress)
			throws Exception {
		LocalDatabase database = new LocalDatabase(port);
		if (database.isAnswering()) {
			return database; // already running
		}
		Optional<Path> installed = (mode == Mode.DOCKER) ? Optional.empty() : findInstalled();
		if ((mode == Mode.INSTALLED) && installed.isEmpty()) {
			throw new IllegalStateException("PostgreSQL 16 is not installed");
		}
		if (installed.isPresent()) {
			progress.accept("Starting the database");
			Path directory = getDirectory(port);
			Path data = directory.resolve("data");
			if (!Files.isRegularFile(data.resolve("PG_VERSION"))) {
				deleteAll(data);
				Files.createDirectories(directory);
				run(installed.get().resolve("initdb"), "-D", data.toString(), "-U", DsqlDataSource.ADMIN_USERNAME,
						"--auth=trust", "-E", "UTF8", "--no-instructions");
			}

			// A server stopped without warning, as by the computer going down or by
			// its container being stopped, leaves its locks behind
			releaseStaleLock(data.resolve("postmaster.pid"), data);
			releaseStaleLock(directory.resolve(".s.PGSQL." + port + ".lock"), data);

			// Kept running by itself once started, with its socket beside its data
			run(installed.get().resolve("pg_ctl"), "-D", data.toString(), "-l",
					directory.resolve("database.log").toString(), "-w", "-t", String.valueOf(timeout.toSeconds()),
					"-o", "-p " + port + " -h " + HOST + " -k " + directory, "start");
		} else {
			progress.accept("Starting the database in Docker");
			String containerName = getContainerName(port);
			OfficeFloorDockerUtil.ensureContainerAvailable(containerName, IMAGE_NAME, TAG_NAME,
					(docker, imageName) -> docker.createContainerCmd(imageName).withName(containerName)
							.withEnv("POSTGRES_USER=" + DsqlDataSource.ADMIN_USERNAME,
									"POSTGRES_DB=" + DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE,
									"POSTGRES_HOST_AUTH_METHOD=trust")
							.withExposedPorts(ExposedPort.tcp(5432))
							.withHostConfig(HostConfig.newHostConfig()
									.withPortBindings(
											new PortBinding(Binding.bindIpAndPort(HOST, port), ExposedPort.tcp(5432)))
									.withSecurityOpts(List.of("no-new-privileges"))));
		}

		// Wait for it to answer
		long end = System.currentTimeMillis() + timeout.toMillis();
		Exception last = null;
		while (System.currentTimeMillis() < end) {
			try (Connection connection = database.getConnection()) {
				connection.createStatement().execute("SELECT 1");
				return database;
			} catch (Exception ex) {
				last = ex;
				Thread.sleep(250);
			}
		}
		throw new IllegalStateException("The database did not answer within " + timeout.toSeconds() + " seconds",
				last);
	}

	/**
	 * Stops it on the port, if running, and removes its data.
	 *
	 * @param port Port.
	 * @throws Exception If fails to stop.
	 */
	public static void stop(int port) throws Exception {

		// Installed
		Path directory = getDirectory(port);
		Path data = directory.resolve("data");
		Optional<Path> installed = findInstalled();
		if (installed.isPresent() && Files.isRegularFile(data.resolve("postmaster.pid"))) {
			try {
				run(installed.get().resolve("pg_ctl"), "-D", data.toString(), "-m", "fast", "-w", "stop");
			} catch (IllegalStateException ex) {
				// Not running
			}
		}
		deleteAll(directory);

		// In Docker
		try {
			new ProcessBuilder("docker", "rm", "--force", getContainerName(port)).redirectErrorStream(true)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
		} catch (IOException ex) {
			// No Docker
		}
	}

	/**
	 * <p>
	 * Releases a lock left by a server that is no longer running.
	 * <p>
	 * PostgreSQL takes a lock as held when any process has the number in it. In a
	 * container started again the numbers are given out again from the start, so
	 * another program often has it, and PostgreSQL would then never start.
	 * <p>
	 * Only the number is replaced, with one no process can have. The rest is left
	 * for PostgreSQL to check, as it refuses to start while a process of the server
	 * stopped still uses its shared memory, which keeps the data safe.
	 *
	 * @param lock Lock file, which may not exist.
	 * @param data Folder of the server's data, which its command names.
	 * @throws IOException If fails to read or write the lock.
	 */
	static void releaseStaleLock(Path lock, Path data) throws IOException {
		if (!Files.isRegularFile(lock)) {
			return;
		}
		String content = Files.readString(lock, StandardCharsets.UTF_8);
		int end = content.indexOf('\n');
		long pid;
		try {
			pid = Long.parseLong(((end < 0) ? content : content.substring(0, end)).trim());
		} catch (NumberFormatException ex) {
			return; // for PostgreSQL to say what is wrong with it
		}
		Optional<ProcessHandle> holder = ProcessHandle.of(pid);
		if (holder.isEmpty()) {
			return; // PostgreSQL finds it stale
		}
		Optional<String> command = holder.get().info().commandLine();
		if (command.isEmpty() || command.get().contains(data.toString())) {
			return; // the server itself, or can not tell
		}
		Files.writeString(lock, NO_PROCESS + ((end < 0) ? "" : content.substring(end)), StandardCharsets.UTF_8);
	}

	/**
	 * Runs a program of PostgreSQL, failing with its output if it fails.
	 */
	private static void run(Path program, String... arguments) throws Exception {
		List<String> command = new ArrayList<>();
		command.add(program.toString());
		command.addAll(List.of(arguments));
		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
		process.getOutputStream().close();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
		if (process.waitFor() != 0) {
			throw new IllegalStateException(program.getFileName() + " failed: " + output);
		}
	}

	/**
	 * Deletes a folder and all in it.
	 */
	private static void deleteAll(Path folder) throws IOException {
		if (!Files.exists(folder)) {
			return;
		}
		try (var paths = Files.walk(folder)) {
			for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	/**
	 * Port.
	 */
	private final int port;

	/**
	 * Instantiate.
	 *
	 * @param port Port.
	 */
	private LocalDatabase(int port) {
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
	 * Obtains where a managed cluster connects in its place.
	 *
	 * @return {@link DatabaseConnect.Target}.
	 */
	public DatabaseConnect.Target getTarget() {
		return new DatabaseConnect.Target(HOST, this.port, "disable");
	}

	/**
	 * Obtains a {@link Connection}. Close it after use.
	 *
	 * @return {@link Connection}.
	 * @throws Exception If fails to connect.
	 */
	public Connection getConnection() throws Exception {
		return DriverManager.getConnection("jdbc:postgresql://" + HOST + ":" + this.port + "/"
				+ DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE, DsqlDataSource.ADMIN_USERNAME, "local");
	}

	/**
	 * Obtains a {@link DataSource} to the database, as DSQL's administrator.
	 *
	 * @return {@link DataSource}.
	 */
	public DataSource getDataSource() {
		PGSimpleDataSource postgres = new PGSimpleDataSource();
		postgres.setServerNames(new String[] { HOST });
		postgres.setPortNumbers(new int[] { this.port });
		postgres.setDatabaseName(DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE);
		postgres.setProperty(PGProperty.SSL_MODE, "disable");
		postgres.setUser(DsqlDataSource.ADMIN_USERNAME);
		postgres.setPassword("local");
		postgres.setApplicationName("OfficeCloud");
		return postgres;
	}

	/**
	 * Removes all in the database, its tables and Flyway's history, so the
	 * migrations are applied again from the start.
	 *
	 * @throws Exception If fails to clear.
	 */
	public void clear() throws Exception {
		try (Connection connection = this.getConnection()) {
			connection.createStatement().execute("DROP SCHEMA IF EXISTS public CASCADE");
			connection.createStatement().execute("CREATE SCHEMA public");
		}
	}

	/**
	 * Indicates whether it answers now.
	 */
	private boolean isAnswering() {
		try (Connection connection = this.getConnection()) {
			return connection.isValid(2);
		} catch (Exception ex) {
			return false;
		}
	}

}
