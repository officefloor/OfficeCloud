package net.officefloor.cloud.awsemulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;

import org.junit.jupiter.api.extension.RegisterExtension;

import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

/**
 * Tests the {@link AwsEmulatorExtension}.
 *
 * @author Daniel Sagenschneider
 */
public class AwsEmulatorExtensionTest {

	@RegisterExtension
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	/**
	 * Ensure the AWS SDK reaches the emulator, and not real AWS.
	 */
	@UsesAwsEmulatorTest
	public void callerIdentity() {
		try (StsClient sts = emulator.client(StsClient.builder())) {
			GetCallerIdentityResponse identity = sts.getCallerIdentity();
			assertEquals(AbstractAwsEmulatorConnectJunit.ACCOUNT_ID, identity.account(),
					"Should be the emulator account");
		}
	}

	/**
	 * Ensure the emulator's files are written for the host to read.
	 */
	@UsesAwsEmulatorTest
	public void emulatorFiles() {
		assertTrue(Files.isReadable(AbstractAwsEmulatorConnectJunit.getEmulatorDirectory(emulator.getPort())
				.resolve(AbstractAwsEmulatorConnectJunit.CA_FILE_NAME)), "Certificate should be readable");
	}

}
