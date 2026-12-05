package net.officefloor.cloud.awsemulator;

import net.officefloor.docker.test.DockerContainerInstance;
import net.officefloor.docker.test.DockerNetworkInstance;
import net.officefloor.docker.test.OfficeFloorDockerUtil;

/**
 * <p>
 * Runs AWS Emulator for tests, through {@link AwsEmulator}: the installed
 * emulator if there is one, otherwise in Docker.
 * {@link AwsEmulator#MODE_SYSTEM_PROPERTY} chooses.
 * <p>
 * In Docker, no image is published by AWS, so the image is built from the
 * official Linux package on first use. The container is locked down: the port
 * is published on the loopback address only, all capabilities are dropped, the
 * file system is read only, it has its own network and telemetry is off.
 *
 * @author Daniel Sagenschneider
 */
public class AbstractAwsEmulatorJunit extends AbstractAwsEmulatorConnectJunit {

	/**
	 * Name of the Docker image.
	 */
	public static final String IMAGE_NAME = AwsEmulator.IMAGE_NAME;

	/**
	 * Tag of the Docker image.
	 */
	public static final String TAG_NAME = AwsEmulator.TAG_NAME;

	/**
	 * Name of the Docker network.
	 */
	public static final String NETWORK_NAME = "officecloud-aws-emulator";

	/**
	 * Ensures the AWS Emulator Docker image is available, building it if not.
	 *
	 * @throws Exception If fails to build the image.
	 */
	public static void ensureImageAvailable() throws Exception {
		AwsEmulator.ensureImageAvailable();
	}

	/**
	 * Obtains the name of the emulator's container.
	 *
	 * @param port Port for the emulator.
	 * @return Name of the container.
	 */
	public static String getContainerName(int port) {
		return AwsEmulator.getContainerName(port);
	}

	/**
	 * Starts AWS Emulator in Docker. If a container for the port is already
	 * running, it is used.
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
		return AwsEmulator.startDocker(port, listenerPortCount, dockerNetworkName);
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

	/**
	 * {@link DockerNetworkInstance}, when in Docker.
	 */
	private DockerNetworkInstance network;

	/**
	 * {@link AwsEmulator} started.
	 */
	private AwsEmulator started;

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

	@Override
	protected void extendStart() throws Exception {
		AwsEmulator.Mode mode = AwsEmulator.getConfiguredMode();
		boolean isDocker = (mode == AwsEmulator.Mode.DOCKER)
				|| ((mode == AwsEmulator.Mode.AUTO) && AwsEmulator.findInstalled().isEmpty());
		if (isDocker) {
			this.network = OfficeFloorDockerUtil.ensureNetworkAvailable(NETWORK_NAME);
		}
		int port = this.getPort();
		int listenerPortCount = this.getLastListenerPort() - port;

		// First start of the run: replace any emulator left running, as the
		// emulator has no reset, so the run begins clean
		if (cleanedPorts.add(port)) {
			AwsEmulator.stop(port);
		}
		this.started = AwsEmulator.ensureRunning(mode, port, listenerPortCount, isDocker ? NETWORK_NAME : null,
				this.getStartTimeout(), (message) -> System.out.println(message));
	}

	@Override
	protected void waitUntilReady() throws Exception {
		this.connected(this.started);
	}

	@Override
	protected void extendStop() throws Exception {
		this.started = null;

		// Left running for the next test class and test run, unless asked to stop
		if (!isStopAfterTests()) {
			this.network = null;
			return;
		}

		try {
			AwsEmulator.stop(this.getPort());
		} finally {
			try {
				if (this.network != null) {
					this.network.close();
				}
			} finally {
				this.network = null;
				cleanedPorts.remove(this.getPort());
			}
		}
	}

}
