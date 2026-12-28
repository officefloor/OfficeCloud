package net.officefloor.cloud.secrets;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.frame.api.manage.OfficeFloor;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException;

/**
 * Tests a secret declared as provided, but not given, stops the application
 * starting with a clear message.
 *
 * @author Daniel Sagenschneider
 */
public class SecretsMissingTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension(); // provides nothing

	@UsesAwsEmulatorTest
	public void missingProvidedSecretIsClear() {
		Throwable failure = assertThrows(Throwable.class, () -> {
			try (OfficeFloor officeFloor = SecretsDeploymentTest.compiler().compileAndOpenOfficeFloor()) {
				// Should fail to open
			}
		});
		Throwable cause = failure;
		while ((cause.getCause() != null) && (cause.getCause() != cause)) {
			cause = cause.getCause();
		}
		String message = String.valueOf(cause.getMessage());
		assertTrue(message.contains("test.provided") && message.contains("must be provided")
				&& message.contains("A test app secret"), message);
		try (SsmClient ssm = emulator.client(SsmClient.builder())) {
			assertThrows(ParameterNotFoundException.class,
					() -> ssm.getParameter((request) -> request.name("/officecloud/" + emulator.getApplication() + "/test.provided")));
		}
	}

}
