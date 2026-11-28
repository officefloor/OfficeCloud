package net.officefloor.cloud.awsemulator;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports.Binding;
import com.github.dockerjava.api.model.Volume;

import net.officefloor.docker.test.DockerContainerInstance;
import net.officefloor.docker.test.DockerNetworkInstance;
import net.officefloor.docker.test.OfficeFloorDockerUtil;

/**
 * <p>
 * Runs AWS Emulator in Docker.
 * <p>
 * No image is published by AWS, so the image is built from the official Linux
 * package on first use. The container is locked down: the port is published on
 * the loopback address only, all capabilities are dropped, the file system is
 * read only, it has its own network and telemetry is off.
 *
 * @author Daniel Sagenschneider
 */
public class AbstractAwsEmulatorJunit extends AbstractAwsEmulatorConnectJunit {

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
	 * Name of the Docker network.
	 */
	public static final String NETWORK_NAME = "officecloud-aws-emulator";

	/**
	 * Home directory of the emulator within the container.
	 */
	private static final String CONTAINER_HOME = "/home/emulator";

	/**
	 * Ensures the AWS Emulator Docker image is available, building it if not.
	 *
	 * @throws Exception If fails to build the image.
	 */
	public static void ensureImageAvailable() throws Exception {
		OfficeFloorDockerUtil.ensureImageAvailable(IMAGE_NAME, TAG_NAME, () -> {
			Path buildDir = Files.createTempDirectory(IMAGE_NAME);
			try (InputStream dockerfile = AbstractAwsEmulatorJunit.class.getResourceAsStream("Dockerfile")) {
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
	 * Obtains the name of the emulator's container.
	 *
	 * @param port Port for the emulator.
	 * @return Name of the container.
	 */
	public static String getContainerName(int port) {
		return IMAGE_NAME + "-" + port;
	}

	/**
	 * <p>
	 * Starts AWS Emulator in Docker.
	 * <p>
	 * If a container for the port is already running, it is used.
	 *
	 * @param port              Port for the emulator.
	 * @param listenerPortCount Number of ports, following the emulator's port,
	 *                          for resource endpoints such as a DSQL cluster.
	 * @param dockerNetworkName Docker network name.
	 * @return {@link DockerContainerInstance} for the running emulator.
	 * @throws Exception If fails to start.
	 */
	public static DockerContainerInstance startAwsEmulator(int port, int listenerPortCount, String dockerNetworkName)
			throws Exception {

		// Ensure the image is available
		ensureImageAvailable();

		// Create the directory first, so it is not created by Docker as root
		Path hostDirectory = getEmulatorDirectory(port);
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
							.withExposedPorts(exposed).withEnv(env)
							.withCmd("-p", String.valueOf(port)).withHostConfig(hostConfig);
					if (containerUser != null) {
						create.withUser(containerUser);
					}
					return create;
				});
	}

	/**
	 * {@link DockerNetworkInstance}.
	 */
	private DockerNetworkInstance network;

	/**
	 * {@link DockerContainerInstance}.
	 */
	private DockerContainerInstance emulator;

	/**
	 * Instantiate with default {@link Configuration}.
	 */
	public AbstractAwsEmulatorJunit() {
		super();
	}

	/**
	 * Instantiate.
	 *
	 * @param configuration {@link Configuration}.
	 */
	public AbstractAwsEmulatorJunit(Configuration configuration) {
		super(configuration);
	}

	/**
	 * Obtains the name of the emulator's container, whose network a Lambda
	 * function container joins.
	 *
	 * @return Name of the container.
	 */
	public String getContainerName() {
		return getContainerName(this.getPort());
	}

	/**
	 * Obtains the port published for a Lambda function run in the emulator's
	 * network. It follows the resource endpoint ports, which the emulator uses
	 * itself.
	 *
	 * @return Port for a Lambda function.
	 */
	public int getLambdaPort() {
		return this.getLastListenerPort() + 1;
	}

	/**
	 * <p>
	 * System property to stop the emulator after each test class. By default it is
	 * left running, so later test classes and later test runs start quickly.
	 * <p>
	 * Either way, the first start in each test run replaces any emulator left
	 * running, so every run begins with a clean emulator.
	 */
	public static final String STOP_SYSTEM_PROPERTY = "officecloud.emulator.stop";

	/**
	 * Ports already given a clean emulator in this test run.
	 */
	private static final java.util.Set<Integer> cleanedPorts = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * Indicates whether to stop the emulator after each test class.
	 *
	 * @return <code>true</code> to stop.
	 */
	public static boolean isStopAfterTests() {
		return Boolean.parseBoolean(System.getProperty(STOP_SYSTEM_PROPERTY, "false"));
	}

	@Override
	protected void extendStart() throws Exception {
		this.network = OfficeFloorDockerUtil.ensureNetworkAvailable(NETWORK_NAME);
		int port = this.getPort();
		int listenerPortCount = this.getLastListenerPort() - port;

		// First start of the run: replace any emulator left running, as the
		// emulator has no reset, so the run begins clean
		if (cleanedPorts.add(port)) {
			Path caFile = getEmulatorDirectory(port).resolve(CA_FILE_NAME);
			if (Files.isRegularFile(caFile)) {
				startAwsEmulator(port, listenerPortCount, NETWORK_NAME).close();
			}
			deleteRunFiles(port);
		}
		this.emulator = startAwsEmulator(port, listenerPortCount, NETWORK_NAME);
	}

	/**
	 * Deletes the files an emulator writes on starting.
	 *
	 * @param port Port of the emulator.
	 * @throws Exception If fails to delete.
	 */
	private static void deleteRunFiles(int port) throws Exception {
		Path directory = getEmulatorDirectory(port);
		for (String fileName : new String[] { CA_FILE_NAME, CREDENTIALS_FILE_NAME, CONFIG_FILE_NAME,
				TRUST_STORE_FILE_NAME }) {
			Files.deleteIfExists(directory.resolve(fileName));
		}
	}

	@Override
	protected void waitUntilReady() throws Exception {
		// On failure, show the container logs
		this.emulator.connectToDockerInstance(() -> {
			super.waitUntilReady();
			return null;
		});
	}

	@Override
	protected void extendStop() throws Exception {

		// Left running for the next test class and test run, unless asked to stop
		if (!isStopAfterTests()) {
			this.emulator = null;
			this.network = null;
			return;
		}

		try {
			try {
				// Stop the emulator
				if (this.emulator != null) {
					this.emulator.close();
				}
			} finally {
				this.emulator = null;

				// Remove the network
				if (this.network != null) {
					this.network.close();
				}
			}
		} finally {
			this.network = null;

			// The container is killed, so remove the files it leaves behind
			cleanedPorts.remove(this.getPort());
			deleteRunFiles(this.getPort());
		}
	}

}
