package net.officefloor.cloud.awsemulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException;

/**
 * Tests {@link AwsEmulator}: kept running and used again, cleaned only by a
 * restart, and removed when stopped.
 *
 * @author Daniel Sagenschneider
 */
public class AwsEmulatorTest {

	/**
	 * Port apart from the other tests' emulator.
	 */
	private static final int PORT = 9697;

	private static final Duration TIMEOUT = Duration.ofMinutes(2);

	@UsesAwsEmulatorTest
	public void keptRunning(@TempDir Path directory) throws Exception {
		List<String> progress = new ArrayList<>();
		AwsEmulator.stop(PORT);
		try {
			AwsEmulator first = AwsEmulator.ensureRunning(AwsEmulator.getConfiguredMode(), PORT, 0, null, TIMEOUT,
					progress::add);
			assertEquals(1, progress.size(), "Started: " + progress);
			if (!first.isDocker()) {
				// Belongs to no one started here, so stopping them leaves it running
				long pid = Long.parseLong(
						Files.readString(AwsEmulator.getDirectory(PORT).resolve(AwsEmulator.PID_FILE_NAME)).trim());
				assertTrue(ProcessHandle.of(pid).isPresent(), "Running");
				assertTrue(ProcessHandle.current().descendants().noneMatch((process) -> process.pid() == pid),
						"Not started by this JVM's processes");
			}
			try (SsmClient ssm = first.configure(SsmClient.builder()).build()) {
				ssm.putParameter((request) -> request.name("/kept").value("made").type("String"));
			}

			// Used again as it is, with what was made in it
			long start = System.currentTimeMillis();
			AwsEmulator again = AwsEmulator.ensureRunning(AwsEmulator.getConfiguredMode(), PORT, 0, null, TIMEOUT,
					progress::add);
			assertTrue((System.currentTimeMillis() - start) < 5000, "Quick, as already running");
			assertEquals(1, progress.size(), "Not started again: " + progress);
			assertEquals(first.getCredentialsProvider().resolveCredentials().accessKeyId(),
					again.getCredentialsProvider().resolveCredentials().accessKeyId());
			try (SsmClient ssm = again.configure(SsmClient.builder()).build()) {
				assertEquals("made", ssm.getParameter((request) -> request.name("/kept")).parameter().value());
			}

			// A program trusts it, and still every other site
			Path trustStore = directory.resolve("truststore.p12");
			again.writeTrustStore(trustStore);
			KeyStore store = KeyStore.getInstance("PKCS12");
			try (InputStream input = Files.newInputStream(trustStore)) {
				store.load(input, AwsEmulator.TRUST_STORE_PASSWORD.toCharArray());
			}
			assertTrue(store.containsAlias("officecloud-aws-emulator-0"));
			assertTrue(store.size() > 10, "JDK's certificates too");
			assertEquals("https://localhost:" + PORT, again.getEnvironment().get("AWS_ENDPOINT_URL"));

			// Restarted clean, with new keys
			AwsEmulator restarted = AwsEmulator.restart(AwsEmulator.getConfiguredMode(), PORT, 0, null, TIMEOUT,
					progress::add);
			assertNotEquals(first.getCredentialsProvider().resolveCredentials().accessKeyId(),
					restarted.getCredentialsProvider().resolveCredentials().accessKeyId());
			try (SsmClient ssm = restarted.configure(SsmClient.builder()).build()) {
				assertThrows(ParameterNotFoundException.class,
						() -> ssm.getParameter((request) -> request.name("/kept")));
			}
		} finally {
			AwsEmulator.stop(PORT);
		}
		assertFalse(AwsEmulator.tryConnect(PORT).isPresent(), "Stopped");
		assertFalse(Files.exists(AwsEmulator.getDirectory(PORT).resolve(AwsEmulator.CA_FILE_NAME)));
	}

	@UsesAwsEmulatorTest
	public void leftoverIdentifierNotKept() throws Exception {
		AwsEmulator.stop(PORT);
		try {
			// An emulator that ended without removing its identifier
			Path directory = AwsEmulator.getDirectory(PORT);
			Files.createDirectories(directory);
			Process ended = new ProcessBuilder("true").start();
			ended.waitFor();
			Files.writeString(directory.resolve(AwsEmulator.PID_FILE_NAME), String.valueOf(ended.pid()));

			// Started afresh, telling where it runs from what it started
			AwsEmulator started = AwsEmulator.ensureRunning(AwsEmulator.Mode.DOCKER, PORT, 0, null, TIMEOUT,
					(message) -> {
					});
			assertTrue(started.isDocker(), "In Docker, not the ended one");
			assertFalse(Files.exists(directory.resolve(AwsEmulator.PID_FILE_NAME)));

			// Nor when the identifier is left beside an emulator that answers
			Files.writeString(directory.resolve(AwsEmulator.PID_FILE_NAME), String.valueOf(ended.pid()));
			assertTrue(AwsEmulator.connect(PORT, TIMEOUT).isDocker(), "Still in Docker");
		} finally {
			AwsEmulator.stop(PORT);
		}
	}

	@Test
	public void modeByName() {
		assertEquals(AwsEmulator.Mode.AUTO, AwsEmulator.Mode.of(null));
		assertEquals(AwsEmulator.Mode.AUTO, AwsEmulator.Mode.of(" "));
		assertEquals(AwsEmulator.Mode.DOCKER, AwsEmulator.Mode.of("docker"));
		assertEquals(AwsEmulator.Mode.INSTALLED, AwsEmulator.Mode.of("Installed"));
	}

}
