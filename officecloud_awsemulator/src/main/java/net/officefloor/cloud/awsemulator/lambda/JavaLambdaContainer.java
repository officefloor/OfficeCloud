package net.officefloor.cloud.awsemulator.lambda;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Volume;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorJunit;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.docker.test.DockerContainerInstance;
import net.officefloor.docker.test.OfficeFloorDockerUtil;
import software.amazon.awssdk.auth.credentials.AwsCredentials;

/**
 * <p>
 * Runs a Java Lambda function in AWS's Lambda base image, next to AWS Emulator
 * in Docker, as AWS Emulator does not run Java functions itself.
 * <p>
 * The image holds the Java runtime client and the Runtime Interface Emulator,
 * which start the function, keep the JVM warm between calls and pass each event
 * to the handler. The container joins the emulator container's network, so
 * <code>https://localhost:&lt;port&gt;</code> reaches the emulator with its own
 * certificate. The function's AWS SDK clients find the emulator through
 * <code>AWS_ENDPOINT_URL</code>, with the run's credentials, and the
 * deployment's settings arrive as environment variables, as on AWS.
 * <p>
 * The Runtime Interface Emulator runs one request at a time, with no memory
 * limit, so it checks behaviour, not timing or load.
 *
 * @author Daniel Sagenschneider
 */
public class JavaLambdaContainer implements FunctionInvoker, AutoCloseable {

	/**
	 * AWS Lambda base image for Java.
	 */
	public static final String IMAGE_NAME = "public.ecr.aws/lambda/java";

	/**
	 * Java version of the image.
	 */
	public static final String TAG_NAME = "21";

	/**
	 * Password of the trust store given to the function. It only holds public
	 * certificates, so it guards nothing.
	 */
	private static final String TRUST_STORE_PASSWORD = "changeit";

	/**
	 * Configures the {@link JavaLambdaContainer}.
	 */
	public static class Configuration {

		private final String handler;

		private final List<Path> classPath = new ArrayList<>();

		private final Map<String, String> environment = new LinkedHashMap<>();

		private Duration startTimeout = Duration.ofSeconds(60);

		/**
		 * Instantiate.
		 *
		 * @param handler Handler, such as
		 *                <code>net.officefloor.cloud.lambda.OfficeCloudLambda::handleRequest</code>.
		 */
		public Configuration(String handler) {
			this.handler = handler;
		}

		/**
		 * Adds to the function's code: a directory of classes, or a jar.
		 *
		 * @param entry Directory or jar.
		 * @return <code>this</code>.
		 */
		public Configuration classPath(Path entry) {
			this.classPath.add(entry);
			return this;
		}

		/**
		 * Uses this JVM's class path as the function's code, as for testing a
		 * module's own handler.
		 *
		 * @return <code>this</code>.
		 */
		public Configuration currentClassPath() {
			// Maven Surefire may start the JVM through a jar naming the class path
			String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
			for (String entry : classPath.split(File.pathSeparator)) {
				if (!entry.isBlank()) {
					this.classPath.add(Paths.get(entry));
				}
			}
			return this;
		}

		/**
		 * Adds an environment variable for the function.
		 *
		 * @param name  Name.
		 * @param value Value.
		 * @return <code>this</code>.
		 */
		public Configuration environment(String name, String value) {
			this.environment.put(name, value);
			return this;
		}

		/**
		 * Specifies how long to wait for the container to start.
		 *
		 * @param startTimeout Time to wait.
		 * @return <code>this</code>.
		 */
		public Configuration startTimeout(Duration startTimeout) {
			this.startTimeout = startTimeout;
			return this;
		}
	}

	/**
	 * Container.
	 */
	private final DockerContainerInstance container;

	/**
	 * Directory holding the function's code and trust store.
	 */
	private final Path directory;

	/**
	 * Address to invoke the function.
	 */
	private final URI invokeUri;

	/**
	 * {@link HttpClient}.
	 */
	private final HttpClient client = HttpClient.newHttpClient();

	/**
	 * Starts the function next to the emulator.
	 *
	 * @param emulator      Running emulator in Docker.
	 * @param configuration {@link Configuration}.
	 * @throws Exception If fails to start.
	 */
	public JavaLambdaContainer(AbstractAwsEmulatorJunit emulator, Configuration configuration) throws Exception {
		int lambdaPort = emulator.getLambdaPort();
		this.invokeUri = URI.create("http://127.0.0.1:" + lambdaPort + "/2015-03-31/functions/function/invocations");

		// Lay out the function's code as Lambda does: classes and lib/*.jar
		this.directory = Files.createTempDirectory("officecloud-lambda");
		Path task = this.directory.resolve("task");
		Path lib = task.resolve("lib");
		Files.createDirectories(lib);
		for (Path entry : configuration.classPath) {
			if (Files.isDirectory(entry)) {
				copyDirectory(entry, task);
			} else if (Files.isRegularFile(entry)) {
				Files.copy(entry, lib.resolve(entry.getFileName()), StandardCopyOption.REPLACE_EXISTING);
			}
		}

		// Trust the JDK's own certificates and the emulator's
		Path trustStore = this.directory.resolve("truststore.p12");
		writeTrustStore(emulator, trustStore);

		// Environment, as on AWS, pointed at the emulator
		AwsCredentials credentials = emulator.getCredentialsProvider().resolveCredentials();
		Map<String, String> environment = new LinkedHashMap<>();
		for (Map.Entry<String, String> setting : emulator.getDeployment().getSettings().entrySet()) {
			environment.put(AwsDeployment.environmentVariable(setting.getKey()), setting.getValue());
		}
		environment.put("AWS_REGION", emulator.getRegion().id());
		environment.put("AWS_DEFAULT_REGION", emulator.getRegion().id());
		environment.put("AWS_ACCESS_KEY_ID", credentials.accessKeyId());
		environment.put("AWS_SECRET_ACCESS_KEY", credentials.secretAccessKey());
		environment.put("AWS_ENDPOINT_URL", "https://localhost:" + emulator.getPort());
		environment.put("JAVA_TOOL_OPTIONS", "-Djavax.net.ssl.trustStore=/opt/officecloud/truststore.p12"
				+ " -Djavax.net.ssl.trustStorePassword=" + TRUST_STORE_PASSWORD + " -Djavax.net.ssl.trustStoreType=PKCS12");
		environment.putAll(configuration.environment);
		List<String> env = new ArrayList<>();
		environment.forEach((name, value) -> env.add(name + "=" + value));

		// Run as the user, so the mounted files can be read
		String user = null;
		if (System.getProperty("os.name", "").toLowerCase().contains("linux")) {
			user = Files.getAttribute(this.directory, "unix:uid") + ":" + Files.getAttribute(this.directory, "unix:gid");
		}
		final String containerUser = user;

		// Start in the emulator's network, listening on the published Lambda port
		String containerName = "officecloud-lambda-" + emulator.getPort();
		String emulatorContainer = emulator.getContainerName();
		removeContainer(containerName); // any left by an earlier run
		this.container = OfficeFloorDockerUtil.ensureContainerAvailable(containerName, IMAGE_NAME, TAG_NAME,
				(docker, imageName) -> {
					HostConfig hostConfig = HostConfig.newHostConfig()
							.withNetworkMode("container:" + emulatorContainer)
							.withBinds(new Bind(task.toString(), new Volume("/var/task")),
									new Bind(trustStore.toString(), new Volume("/opt/officecloud/truststore.p12")))
							.withCapDrop(Capability.ALL).withSecurityOpts(List.of("no-new-privileges"))
							.withReadonlyRootfs(true).withTmpFs(Map.of("/tmp", "rw,size=512m"));
					var create = docker.createContainerCmd(imageName).withName(containerName).withEnv(env)
							.withEntrypoint("/usr/local/bin/aws-lambda-rie")
							.withCmd("--runtime-interface-emulator-address", "0.0.0.0:" + lambdaPort,
									"/var/runtime/bootstrap", configuration.handler)
							.withHostConfig(hostConfig);
					if (containerUser != null) {
						create.withUser(containerUser);
					}
					return create;
				});

		// Wait until the Runtime Interface Emulator answers
		this.container.connectToDockerInstance(() -> {
			long end = System.currentTimeMillis() + configuration.startTimeout.toMillis();
			URI ready = URI.create("http://127.0.0.1:" + lambdaPort + "/");
			for (;;) {
				try {
					this.client.send(HttpRequest.newBuilder(ready).timeout(Duration.ofSeconds(2)).build(),
							HttpResponse.BodyHandlers.discarding());
					return null; // answering
				} catch (IOException ex) {
					if (System.currentTimeMillis() > end) {
						throw new IllegalStateException("Lambda container did not start in time", ex);
					}
					Thread.sleep(100);
				}
			}
		});
	}

	/**
	 * Removes a container, if there is one.
	 *
	 * @param containerName Name of the container.
	 * @throws IOException If fails to connect to Docker.
	 */
	private static void removeContainer(String containerName) throws IOException {
		DockerClientConfig config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
		try (DockerClient docker = DockerClientImpl.getInstance(config, new ApacheDockerHttpClient.Builder()
				.dockerHost(config.getDockerHost()).sslConfig(config.getSSLConfig()).build())) {
			for (Container container : docker.listContainersCmd().withShowAll(true)
					.withNameFilter(List.of(containerName)).exec()) {
				for (String name : container.getNames()) {
					if (name.equals("/" + containerName)) {
						docker.removeContainerCmd(container.getId()).withForce(true).exec();
					}
				}
			}
		}
	}

	/**
	 * Writes a trust store of the JDK's own certificates and the emulator's.
	 *
	 * @param emulator   Emulator.
	 * @param trustStore Trust store file.
	 * @throws Exception If fails to write.
	 */
	private static void writeTrustStore(AbstractAwsEmulatorConnectJunit emulator, Path trustStore) throws Exception {
		KeyStore store = KeyStore.getInstance("PKCS12");
		store.load(null, null);
		Path cacerts = Paths.get(System.getProperty("java.home"), "lib", "security", "cacerts");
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
		Path ca = AbstractAwsEmulatorConnectJunit.getEmulatorDirectory(emulator.getPort())
				.resolve(AbstractAwsEmulatorConnectJunit.CA_FILE_NAME);
		try (InputStream input = Files.newInputStream(ca)) {
			int index = 0;
			for (Certificate certificate : CertificateFactory.getInstance("X.509").generateCertificates(input)) {
				store.setCertificateEntry("officecloud-aws-emulator-" + (index++), certificate);
			}
		}
		try (OutputStream output = Files.newOutputStream(trustStore)) {
			store.store(output, TRUST_STORE_PASSWORD.toCharArray());
		}
	}

	/**
	 * Copies a directory's contents.
	 *
	 * @param source Source directory.
	 * @param target Target directory.
	 * @throws IOException If fails to copy.
	 */
	private static void copyDirectory(Path source, Path target) throws IOException {
		try (Stream<Path> paths = Files.walk(source)) {
			for (Path path : (Iterable<Path>) paths::iterator) {
				Path destination = target.resolve(source.relativize(path).toString());
				if (Files.isDirectory(path)) {
					Files.createDirectories(destination);
				} else {
					Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
	}

	/*
	 * ===================== FunctionInvoker ======================
	 */

	@Override
	public synchronized String invoke(String event) throws IOException, InterruptedException {
		HttpResponse<String> response = this.client.send(
				HttpRequest.newBuilder(this.invokeUri).POST(HttpRequest.BodyPublishers.ofString(event))
						.header("Content-Type", "application/json").build(),
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() != 200) {
			throw new IOException("Lambda invoke failed with status " + response.statusCode());
		}
		return response.body();
	}

	/*
	 * ===================== AutoCloseable ======================
	 */

	@Override
	public void close() throws IOException {
		try {
			this.container.close();
		} finally {
			try (Stream<Path> paths = Files.walk(this.directory)) {
				for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) {
					Files.deleteIfExists(path);
				}
			}
		}
	}

}
