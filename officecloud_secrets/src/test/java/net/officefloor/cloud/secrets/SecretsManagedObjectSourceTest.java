package net.officefloor.cloud.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.test.managedobject.ManagedObjectLoaderUtil;
import net.officefloor.compile.test.managedobject.ManagedObjectTypeBuilder;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.Parameter;
import software.amazon.awssdk.services.ssm.model.ParameterType;

/**
 * Tests the {@link SecretsManagedObjectSource} against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class SecretsManagedObjectSourceTest {

	private static final String SECRET_NAME = "test.password";

	private static final String SECRET_VALUE = "local-test-secret";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator).secret(SECRET_NAME, SECRET_VALUE);

	/**
	 * Ensure correct specification.
	 */
	@Test
	public void specification() {
		ManagedObjectLoaderUtil.validateSpecification(SecretsManagedObjectSource.class);
	}

	/**
	 * Ensure correct meta-data.
	 */
	@Test
	public void metaData() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(Secrets.class);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, SecretsManagedObjectSource.class);
	}

	/**
	 * Ensure the extension stores the secret encrypted.
	 */
	@UsesAwsEmulatorTest
	public void storedAsSecureString() {
		var parameter = secrets.getSsmClient()
				.getParameter((request) -> request
						.name(ParameterStoreSecrets.getParameterName(SecretsManagedObjectSource.DEFAULT_PATH, SECRET_NAME)))
				.parameter();
		assertEquals(ParameterType.SECURE_STRING, parameter.type(), "Should be a secure string");
		assertFalse(SECRET_VALUE.equals(parameter.value()), "Should not be readable without decryption");
	}

	/**
	 * Ensure the secret is injected into an OfficeFloor function.
	 */
	@UsesAwsEmulatorTest
	public void injectSecret() throws Throwable {
		SecretSection.secret = null;
		SecretSection.failure = null;
		try (OfficeFloor officeFloor = compile()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.service", SECRET_NAME);
		}
		assertNotNull(SecretSection.secret, "Should obtain secret");
		assertEquals(SECRET_VALUE, SecretSection.secret.reveal(), "Incorrect secret");
		assertFalse(SecretSection.secret.toString().contains(SECRET_VALUE), "Should not print secret value");
	}

	/**
	 * Ensure a missing secret is reported by name.
	 */
	@UsesAwsEmulatorTest
	public void missingSecret() throws Throwable {
		SecretSection.secret = null;
		SecretSection.failure = null;
		try (OfficeFloor officeFloor = compile()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.service", "missing");
		}
		assertTrue(SecretSection.failure instanceof SecretNotFoundException,
				"Should not find secret: " + SecretSection.failure);
		assertEquals("missing", ((SecretNotFoundException) SecretSection.failure).getSecretName());
	}

	private static OfficeFloor compile() throws Exception {
		CompileOfficeFloor compile = new CompileOfficeFloor();
		compile.office((context) -> {
			context.getOfficeArchitect()
					.addOfficeManagedObjectSource("SECRETS", SecretsManagedObjectSource.class.getName())
					.addOfficeManagedObject("SECRETS", ManagedObjectScope.THREAD);
			context.addSection("SECTION", SecretSection.class);
		});
		return compile.compileAndOpenOfficeFloor();
	}

	public static class SecretSection {

		private static volatile Secret secret;

		private static volatile Throwable failure;

		public void service(@Parameter String name, Secrets secrets) {
			try {
				secret = secrets.getSecret(name);
			} catch (Throwable ex) {
				failure = ex;
			}
		}
	}

}
