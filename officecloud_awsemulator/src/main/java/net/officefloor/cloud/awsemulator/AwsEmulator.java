package net.officefloor.cloud.awsemulator;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports.Binding;
import com.github.dockerjava.api.model.Volume;

import net.officefloor.docker.test.DockerContainerInstance;
import net.officefloor.docker.test.OfficeFloorDockerUtil;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;
import software.amazon.awssdk.core.client.config.SdkAdvancedClientOption;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.profiles.Profile;
import software.amazon.awssdk.profiles.ProfileFile;
import software.amazon.awssdk.profiles.ProfileProperty;
import software.amazon.awssdk.regions.Region;

/**
 * <p>
 * AWS Emulator on a port of this computer, kept running between uses, so each
 * test run and each run of an application starts quickly.
 * <p>
 * It is the installed emulator, as in OfficeAssistant's image, or the emulator
 * in Docker, built from the official Linux package. Either way it listens only
 * on the loopback address, with telemetry off. The emulator has no reset, so
 * whoever uses it removes what they deployed, and a clean emulator is had only
 * by {@link #restart}.
 * <p>
 * The tests' extensions and OfficeBuild's running of an application both start
 * it here, so they are kept the same.
 *
 * @author Daniel Sagenschneider
 */
public class AwsEmulator {

	/**
	 * How the emulator is run.
	 */
	public enum Mode {

		/**
		 * The installed emulator if there is one, otherwise in Docker.
		 */
		AUTO,

		/**
		 * Only the installed emulator.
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
	 * System property choosing the {@link Mode}: <code>auto</code>,
	 * <code>installed</code> or <code>docker</code>.
	 */
	public static final String MODE_SYSTEM_PROPERTY = "officecloud.emulator.mode";

	/**
	 * Environment variable choosing the {@link Mode}, when the system property is
	 * not set.
	 */
	public static final String MODE_ENVIRONMENT_VARIABLE = "OFFICECLOUD_EMULATOR_MODE";

	/**
	 * Region of the emulator.
	 */
	public static final Region REGION = Region.US_EAST_1;

	/**
	 * Name of the Docker image. A single name keeps it out of user namespaces on
	 * Docker Hub, so an image of the same name cannot be pulled in its place.
	 */
	public static final String IMAGE_NAME = "officecloud-aws-emulator";

	/**
	 * <p>
	 * Tag of the Docker image.
	 * <p>
	 * The image is built from the latest emulator release when not yet
	 * available. To move to a newer release, remove the image with
	 * <code>docker image rm officecloud-aws-emulator:latest</code>.
	 */
	public static final String TAG_NAME = "latest";

	/**
	 * File of the emulator's certificate, written on each start.
	 */
	public static final String CA_FILE_NAME = "ca.pem";

	/**
	 * File of the emulator's keys, written on each start.
	 */
	public static final String CREDENTIALS_FILE_NAME = "emulator_credentials";

	/**
	 * File of the emulator's AWS configuration, written on each start.
	 */
	public static final String CONFIG_FILE_NAME = "config";

	/**
	 * File of the trust store written for programs reaching the emulator.
	 */
	public static final String TRUST_STORE_FILE_NAME = "truststore.p12";

	/**
	 * File of the installed emulator's process identifier, so it is found again.
	 */
	public static final String PID_FILE_NAME = "emulator.pid";

	/**
	 * File of the installed emulator's output.
	 */
	public static final String LOG_FILE_NAME = "emulator.log";

	/**
	 * Password of a written trust store. It holds only public certificates, so it
	 * is the JDK's usual one.
	 */
	public static final String TRUST_STORE_PASSWORD = "changeit";

	/**
	 * Where the Linux package installs the emulator.
	 */
	private static final Path PACKAGE_INSTALL = Path.of("/opt/aws-emulator/bin/aws-emulator");

	/**
	 * Home directory of the emulator within the container.
	 */
	private static final String CONTAINER_HOME = "/home/emulator";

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
	 * Finds the installed emulator.
	 *
	 * @return Installed emulator, or empty if not installed.
	 */
	public static Optional<Path> findInstalled() {
		String path = System.getenv("PATH");
		if (path != null) {
			for (String folder : path.split(File.pathSeparator)) {
				if (!folder.isEmpty()) {
					Path candidate = Path.of(folder, "aws-emulator");
					if (Files.isExecutable(candidate)) {
						return Optional.of(candidate);
					}
				}
			}
		}
		return Files.isExecutable(PACKAGE_INSTALL) ? Optional.of(PACKAGE_INSTALL) : Optional.empty();
	}

	/**
	 * Obtains the directory the emulator writes its files to for a port.
	 *
	 * @param port Port of the emulator.
	 * @return Directory.
	 */
	public static Path getDirectory(int port) {
		return Path.of(System.getProperty("user.home"), ".aws", "emulator", String.valueOf(port));
	}

	/**
	 * Obtains the name of the emulator's container for a port.
	 *
	 * @param port Port of the emulator.
	 * @return Name of the container.
	 */
	public static String getContainerName(int port) {
		return IMAGE_NAME + "-" + port;
	}

	/**
	 * Ensures the Docker image is available, building it if not.
	 *
	 * @throws Exception If fails to build the image.
	 */
	public static void ensureImageAvailable() throws Exception {
		OfficeFloorDockerUtil.ensureImageAvailable(IMAGE_NAME, TAG_NAME, () -> {
			Path buildDir = Files.createTempDirectory(IMAGE_NAME);
			try (InputStream dockerfile = AwsEmulator.class.getResourceAsStream("Dockerfile")) {
				if (dockerfile == null) {
					throw new IllegalStateException("Dockerfile for AWS Emulator not on class path");
				}
				Files.copy(dockerfile, buildDir.resolve("Dockerfile"), StandardCopyOption.REPLACE_EXISTING);
			}
			File dir = buildDir.toFile();
			dir.deleteOnExit();
			buildDir.resolve("Dockerfile").toFile().deleteOnExit();
			return dir;
		});
	}

	/**
	 * <p>
	 * Ensures the emulator is running on the port, starting it if not, and
	 * connects to it.
	 * <p>
	 * An emulator already answering on the port is used as it is, with what is
	 * deployed to it.
	 *
	 * @param mode              {@link Mode}.
	 * @param port              Port of the emulator.
	 * @param listenerPortCount Number of ports, following the emulator's port,
	 *                          for resource endpoints such as a DSQL cluster.
	 * @param dockerNetwork     Docker network to join, or <code>null</code>.
	 *                          Only used in Docker.
	 * @param timeout           Longest to wait for it to answer.
	 * @param progress          Receives what is being done.
	 * @return {@link AwsEmulator}.
	 * @throws Exception If fails to start.
	 */
	public static AwsEmulator ensureRunning(Mode mode, int port, int listenerPortCount, String dockerNetwork,
			Duration timeout, Consumer<String> progress) throws Exception {

		// Already running, so used as it is
		Optional<AwsEmulator> running = tryConnect(port);
		if (running.isPresent()) {
			return running.get();
		}

		// Start it, once whatever an earlier start left is stopped, as it does not
		// answer, with none of its files read, such as its process identifier
		stop(port);
		Path directory = getDirectory(port);
		Files.createDirectories(directory);
		Optional<Path> installed = (mode == Mode.DOCKER) ? Optional.empty() : findInstalled();
		if ((mode == Mode.INSTALLED) && installed.isEmpty()) {
			throw new IllegalStateException("AWS Emulator is not installed");
		}
		if (installed.isPresent()) {
			progress.accept("Starting AWS Emulator");

			// Through a shell that ends at once, so the emulator belongs to no one
			// started here, and stopping them, such as a run and all it started,
			// leaves it running. Found again by its identifier.
			List<String> command = new ArrayList<>(List.of("/bin/sh", "-c",
					"nohup \"$0\" \"$@\" > \"$EMULATOR_LOG\" 2>&1 < /dev/null & echo $!",
					installed.get().toString(), "-p", String.valueOf(port), "-t", "off"));
			ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
			builder.environment().put("EMULATOR_LOG", directory.resolve(LOG_FILE_NAME).toString());
			builder.environment().put("EMULATOR_TELEMETRY", "off");
			if (listenerPortCount > 0) {
				builder.environment().put("EMULATOR_LISTENER_PORT_RANGE",
						(port + 1) + "-" + (port + listenerPortCount));
			}
			Process shell = builder.start();
			String pid = new String(shell.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
					.trim();
			shell.waitFor();
			ProcessHandle process;
			try {
				process = ProcessHandle.of(Long.parseLong(pid))
						.orElseThrow(() -> new IllegalStateException("AWS Emulator stopped as it started"));
			} catch (NumberFormatException ex) {
				throw new IllegalStateException("AWS Emulator did not start: " + pid);
			}
			Files.writeString(directory.resolve(PID_FILE_NAME), pid);
			try {
				return connect(port, timeout, process);
			} catch (Exception ex) {
				stop(port);
				throw new IllegalStateException(ex.getMessage() + logTail(directory.resolve(LOG_FILE_NAME)), ex);
			}
		}

		progress.accept("Starting AWS Emulator in Docker");
		DockerContainerInstance container = startDocker(port, listenerPortCount, dockerNetwork);
		try {
			return container.connectToDockerInstance(() -> connect(port, timeout, null)); // logs on failure
		} catch (Exception ex) {
			stop(port);
			throw ex;
		} catch (Throwable ex) {
			stop(port);
			throw new IllegalStateException("AWS Emulator failed to start", ex);
		}
	}

	/**
	 * Restarts the emulator on the port, so it is clean.
	 *
	 * @param mode              {@link Mode}.
	 * @param port              Port of the emulator.
	 * @param listenerPortCount Number of ports for resource endpoints.
	 * @param dockerNetwork     Docker network to join, or <code>null</code>.
	 * @param timeout           Longest to wait for it to answer.
	 * @param progress          Receives what is being done.
	 * @return {@link AwsEmulator}.
	 * @throws Exception If fails to start.
	 */
	public static AwsEmulator restart(Mode mode, int port, int listenerPortCount, String dockerNetwork,
			Duration timeout, Consumer<String> progress) throws Exception {
		stop(port);
		return ensureRunning(mode, port, listenerPortCount, dockerNetwork, timeout, progress);
	}

	/**
	 * Stops the emulator on the port, if running, and removes its files.
	 *
	 * @param port Port of the emulator.
	 * @throws Exception If fails to stop.
	 */
	public static void stop(int port) throws Exception {
		Path directory = getDirectory(port);

		// Installed, found by its identifier
		Optional<ProcessHandle> process = installedProcess(port);
		if (process.isPresent()) {
			process.get().destroy();
			try {
				process.get().onExit().get(10, java.util.concurrent.TimeUnit.SECONDS);
			} catch (java.util.concurrent.TimeoutException ex) {
				process.get().destroyForcibly();
			}
		}
		Files.deleteIfExists(directory.resolve(PID_FILE_NAME));

		// In Docker
		if (isDockerAvailable()) {
			new ProcessBuilder("docker", "rm", "--force", getContainerName(port)).redirectErrorStream(true)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
		}

		deleteRunFiles(port);
	}

	/**
	 * Obtains the installed emulator running on the port: the process its
	 * identifier names, only while that is still an emulator, as an identifier
	 * may be used again by another process once it ends.
	 *
	 * @param port Port of the emulator.
	 * @return Its process, or empty if none.
	 */
	private static Optional<ProcessHandle> installedProcess(int port) {
		Path pidFile = getDirectory(port).resolve(PID_FILE_NAME);
		try {
			long pid = Long.parseLong(Files.readString(pidFile).trim());
			return ProcessHandle.of(pid).filter(ProcessHandle::isAlive)
					.filter((process) -> process.info().command().orElse("").endsWith("aws-emulator"));
		} catch (IOException | NumberFormatException ex) {
			return Optional.empty(); // none, or not an identifier
		}
	}

	/**
	 * Connects to the emulator running on the port.
	 *
	 * @param port    Port of the emulator.
	 * @param timeout Longest to wait for it to answer.
	 * @return {@link AwsEmulator}.
	 * @throws Exception If it does not answer in time.
	 */
	public static AwsEmulator connect(int port, Duration timeout) throws Exception {
		return connect(port, timeout, null);
	}

	/**
	 * Connects to the emulator, if it answers on the port at once.
	 *
	 * @param port Port of the emulator.
	 * @return {@link AwsEmulator}, or empty if not running.
	 */
	public static Optional<AwsEmulator> tryConnect(int port) {
		Path directory = getDirectory(port);
		if (!Files.isRegularFile(directory.resolve(CA_FILE_NAME))) {
			return Optional.empty();
		}
		try {
			return Optional.of(connect(port, Duration.ofSeconds(2), null));
		} catch (Exception ex) {
			return Optional.empty();
		}
	}

	/**
	 * Deletes the files an emulator writes on starting.
	 *
	 * @param port Port of the emulator.
	 * @throws Exception If fails to delete.
	 */
	public static void deleteRunFiles(int port) throws Exception {
		Path directory = getDirectory(port);
		for (String fileName : new String[] { CA_FILE_NAME, CREDENTIALS_FILE_NAME, CONFIG_FILE_NAME,
				TRUST_STORE_FILE_NAME }) {
			Files.deleteIfExists(directory.resolve(fileName));
		}
	}

	/**
	 * <p>
	 * Starts the emulator in Docker.
	 * <p>
	 * If a container for the port is already running, it is used.
	 *
	 * @param port              Port for the emulator.
	 * @param listenerPortCount Number of ports, following the emulator's port,
	 *                          for resource endpoints such as a DSQL cluster.
	 * @param dockerNetworkName Docker network name, or <code>null</code>.
	 * @return {@link DockerContainerInstance} for the running emulator.
	 * @throws Exception If fails to start.
	 */
	public static DockerContainerInstance startDocker(int port, int listenerPortCount, String dockerNetworkName)
			throws Exception {

		// Ensure the image is available
		ensureImageAvailable();

		// Create the directory first, so it is not created by Docker as root
		Path hostDirectory = getDirectory(port);
		Files.createDirectories(hostDirectory);

		// On Linux, run as the user so the written files belong to them
		String user = null;
		if (System.getProperty("os.name", "").toLowerCase().contains("linux")) {
			Object uid = Files.getAttribute(hostDirectory, "unix:uid");
			Object gid = Files.getAttribute(hostDirectory, "unix:gid");
			user = uid + ":" + gid;
		}
		final String containerUser = user;

		// Start the container
		final String containerName = getContainerName(port);
		final String containerDirectory = CONTAINER_HOME + "/.aws/emulator/" + port;

		// Publish the emulator port, resource endpoint ports and the port for a
		// Lambda function run next to the emulator, on loopback only
		List<PortBinding> bindings = new ArrayList<>();
		List<ExposedPort> exposed = new ArrayList<>();
		for (int publish = port; publish <= (port + listenerPortCount + 1); publish++) {
			bindings.add(new PortBinding(Binding.bindIpAndPort("127.0.0.1", publish), ExposedPort.tcp(publish)));
			exposed.add(ExposedPort.tcp(publish));
		}
		List<String> env = new ArrayList<>(List.of("EMULATOR_TELEMETRY=off"));
		if (listenerPortCount > 0) {
			env.add("EMULATOR_LISTENER_PORT_RANGE=" + (port + 1) + "-" + (port + listenerPortCount));
		}

		return OfficeFloorDockerUtil.ensureContainerAvailable(containerName, IMAGE_NAME, TAG_NAME,
				(docker, imageName) -> {
					HostConfig hostConfig = HostConfig.newHostConfig().withPortBindings(bindings)
							.withBinds(new Bind(hostDirectory.toString(), new Volume(containerDirectory)))
							.withCapDrop(Capability.ALL).withSecurityOpts(List.of("no-new-privileges"))
							.withReadonlyRootfs(true).withNetworkMode(dockerNetworkName);
					var create = docker.createContainerCmd(imageName).withName(containerName)
							.withExposedPorts(exposed).withEnv(env).withCmd("-p", String.valueOf(port))
							.withHostConfig(hostConfig);
					if (containerUser != null) {
						create.withUser(containerUser);
					}
					return create;
				});
	}

	/**
	 * Indicates whether Docker can be run.
	 */
	private static boolean isDockerAvailable() {
		try {
			return new ProcessBuilder("docker", "version").redirectErrorStream(true)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
		} catch (Exception ex) {
			return false;
		}
	}

	/**
	 * Waits until the emulator answers, then loads this start's certificate and
	 * keys. Keys are never logged.
	 */
	private static AwsEmulator connect(int port, Duration timeout, ProcessHandle process) throws Exception {
		Path directory = getDirectory(port);
		Path caFile = directory.resolve(CA_FILE_NAME);
		Path credentialsFile = directory.resolve(CREDENTIALS_FILE_NAME);
		URI endpoint = URI.create("https://127.0.0.1:" + port);
		URI health = endpoint.resolve("/__admin/health");
		long end = System.currentTimeMillis() + timeout.toMillis();
		Exception last = null;
		do {
			if ((process != null) && !process.isAlive()) {
				throw new IllegalStateException("AWS Emulator stopped as it started");
			}
			try {
				if (Files.isRegularFile(caFile) && Files.isRegularFile(credentialsFile)) {

					// Trust only this start's certificate
					TrustManager[] trust = loadTrustManagers(caFile);
					SSLContext ssl = SSLContext.getInstance("TLS");
					ssl.init(null, trust, null);
					HttpResponse<String> response = HttpClient.newBuilder().sslContext(ssl)
							.connectTimeout(Duration.ofSeconds(2)).build()
							.send(HttpRequest.newBuilder(health).timeout(Duration.ofSeconds(5)).GET().build(),
									HttpResponse.BodyHandlers.ofString());
					if ((response.statusCode() == 200) && "ok".equals(response.body().trim())) {
						return new AwsEmulator(port, endpoint, trust, loadCredentials(credentialsFile));
					}
					last = new IllegalStateException(
							"AWS Emulator health check returned status " + response.statusCode());
				}
			} catch (Exception ex) {
				last = ex; // not ready yet
			}
			Thread.sleep(200);
		} while (System.currentTimeMillis() < end);
		throw new IllegalStateException("AWS Emulator not ready on port " + port + " within " + timeout.toSeconds()
				+ " seconds" + ((last != null) ? ": " + last.getMessage() : ""), last);
	}

	/**
	 * Gives the last lines of the installed emulator's output.
	 */
	private static String logTail(Path log) {
		try {
			List<String> lines = Files.readAllLines(log);
			return lines.isEmpty() ? ""
					: "\n" + String.join("\n", lines.subList(Math.max(0, lines.size() - 20), lines.size()));
		} catch (Exception ex) {
			return "";
		}
	}

	/**
	 * Loads {@link TrustManager} instances trusting only the certificates in the
	 * file.
	 *
	 * @param caFile PEM certificate file.
	 * @return {@link TrustManager} instances.
	 * @throws Exception If fails to load the certificates.
	 */
	private static TrustManager[] loadTrustManagers(Path caFile) throws Exception {
		KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
		keyStore.load(null, null);
		Collection<? extends Certificate> certificates = loadCertificates(caFile);
		if (certificates.isEmpty()) {
			throw new IllegalStateException("No certificate in " + caFile);
		}
		int index = 0;
		for (Certificate certificate : certificates) {
			keyStore.setCertificateEntry("aws-emulator-" + (index++), certificate);
		}
		TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
		factory.init(keyStore);
		return factory.getTrustManagers();
	}

	/**
	 * Loads the certificates of a PEM file.
	 */
	private static Collection<? extends Certificate> loadCertificates(Path pem) throws Exception {
		try (InputStream input = Files.newInputStream(pem)) {
			return CertificateFactory.getInstance("X.509").generateCertificates(input);
		}
	}

	/**
	 * Loads this start's credentials. The values are never logged.
	 *
	 * @param credentialsFile Credentials file written by the emulator.
	 * @return {@link AwsCredentialsProvider}.
	 */
	private static AwsCredentialsProvider loadCredentials(Path credentialsFile) {
		ProfileFile profiles = ProfileFile.builder().content(credentialsFile).type(ProfileFile.Type.CREDENTIALS)
				.build();
		Map<String, Profile> all = profiles.profiles();
		Profile profile = all.containsKey("default") ? all.get("default")
				: all.values().stream().findFirst().orElseThrow(
						() -> new IllegalStateException("No profile in AWS Emulator credentials file"));
		String accessKey = profile.property(ProfileProperty.AWS_ACCESS_KEY_ID)
				.orElseThrow(() -> new IllegalStateException("No access key in AWS Emulator credentials file"));
		String secretKey = profile.property(ProfileProperty.AWS_SECRET_ACCESS_KEY)
				.orElseThrow(() -> new IllegalStateException("No secret key in AWS Emulator credentials file"));
		return StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
	}

	/**
	 * Port of the emulator.
	 */
	private final int port;

	/**
	 * Address of the emulator.
	 */
	private final URI endpoint;

	/**
	 * Trusts only this start's certificate.
	 */
	private final TrustManager[] trustManagers;

	/**
	 * This start's keys.
	 */
	private final AwsCredentialsProvider credentialsProvider;

	/**
	 * Instantiate.
	 */
	private AwsEmulator(int port, URI endpoint, TrustManager[] trustManagers,
			AwsCredentialsProvider credentialsProvider) {
		this.port = port;
		this.endpoint = endpoint;
		this.trustManagers = trustManagers;
		this.credentialsProvider = credentialsProvider;
	}

	/**
	 * Obtains the port of the emulator.
	 *
	 * @return Port.
	 */
	public int getPort() {
		return this.port;
	}

	/**
	 * Obtains the address of the emulator.
	 *
	 * @return Address.
	 */
	public URI getEndpoint() {
		return this.endpoint;
	}

	/**
	 * Obtains the region of the emulator.
	 *
	 * @return {@link Region}.
	 */
	public Region getRegion() {
		return REGION;
	}

	/**
	 * Obtains the {@link TrustManager} instances trusting only this start's
	 * certificate.
	 *
	 * @return {@link TrustManager} instances.
	 */
	public TrustManager[] getTrustManagers() {
		return this.trustManagers.clone();
	}

	/**
	 * Obtains this start's keys.
	 *
	 * @return {@link AwsCredentialsProvider}.
	 */
	public AwsCredentialsProvider getCredentialsProvider() {
		return this.credentialsProvider;
	}

	/**
	 * Indicates whether it runs in Docker.
	 *
	 * @return <code>true</code> if in Docker.
	 */
	public boolean isDocker() {
		return installedProcess(this.port).isEmpty();
	}

	/**
	 * Obtains the environment for a program reaching the emulator, as the AWS SDK
	 * reads it. Only for a program started here: it holds this start's keys.
	 *
	 * @return Environment variables.
	 */
	public Map<String, String> getEnvironment() {
		AwsCredentials credentials = this.credentialsProvider.resolveCredentials();
		Map<String, String> environment = new LinkedHashMap<>();
		environment.put("AWS_ENDPOINT_URL", "https://localhost:" + this.port);
		environment.put("AWS_ACCESS_KEY_ID", credentials.accessKeyId());
		environment.put("AWS_SECRET_ACCESS_KEY", credentials.secretAccessKey());
		environment.put("AWS_REGION", REGION.id());
		environment.put("AWS_DEFAULT_REGION", REGION.id());
		environment.put("AWS_EC2_METADATA_DISABLED", "true");
		return environment;
	}

	/**
	 * Writes a trust store holding the JDK's certificates with this start's
	 * certificate added, so a program trusts the emulator and still every other
	 * site. Its password is {@link #TRUST_STORE_PASSWORD}.
	 *
	 * @param file Trust store file to write, in PKCS 12.
	 * @throws Exception If fails to write.
	 */
	public void writeTrustStore(Path file) throws Exception {
		KeyStore store = KeyStore.getInstance("PKCS12");
		store.load(null, null);
		Path cacerts = Path.of(System.getProperty("java.home"), "lib", "security", "cacerts");
		if (Files.isRegularFile(cacerts)) {
			KeyStore jdk = KeyStore.getInstance(KeyStore.getDefaultType());
			try (InputStream input = Files.newInputStream(cacerts)) {
				jdk.load(input, null);
			}
			for (String alias : java.util.Collections.list(jdk.aliases())) {
				if (jdk.isCertificateEntry(alias)) {
					store.setCertificateEntry(alias, jdk.getCertificate(alias));
				}
			}
		}
		int index = 0;
		for (Certificate certificate : loadCertificates(getDirectory(this.port).resolve(CA_FILE_NAME))) {
			store.setCertificateEntry("officecloud-aws-emulator-" + (index++), certificate);
		}
		if (file.getParent() != null) {
			Files.createDirectories(file.getParent());
		}
		try (OutputStream output = Files.newOutputStream(file)) {
			store.store(output, TRUST_STORE_PASSWORD.toCharArray());
		}
	}

	/**
	 * Configures an AWS SDK client builder to reach the emulator. Allows further
	 * configuration before building.
	 *
	 * @param <B>     Client builder type.
	 * @param <C>     Client type.
	 * @param builder AWS SDK client builder.
	 * @return Configured builder.
	 */
	public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
		TrustManager[] trust = this.getTrustManagers();
		builder.endpointOverride(this.endpoint);
		builder.region(REGION);
		builder.credentialsProvider(this.credentialsProvider);
		builder.httpClientBuilder(UrlConnectionHttpClient.builder().tlsTrustManagersProvider(() -> trust));
		builder.overrideConfiguration(
				(override) -> override.putAdvancedOption(SdkAdvancedClientOption.DISABLE_HOST_PREFIX_INJECTION, true));
		return builder;
	}

}
