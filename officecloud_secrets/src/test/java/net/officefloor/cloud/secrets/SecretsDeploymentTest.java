package net.officefloor.cloud.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate.SecretSource;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.Parameter;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.ParameterType;

/**
 * Tests the secrets an application declares while compiling are written for
 * it, in AWS Emulator, before it starts.
 *
 * @author Daniel Sagenschneider
 */
public class SecretsDeploymentTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension().provideSecret("test.provided",
			"given-by-the-developer");

	/**
	 * A module needing secrets, as the sign in module does.
	 */
	public static class NeedsSecretsManagedObjectSource extends AbstractManagedObjectSource<None, None>
			implements ManagedObject {

		static volatile String provided = "test.provided";

		@Override
		protected void loadSpecification(SpecificationContext context) {
		}

		@Override
		protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
			context.setObjectClass(String.class);
			AwsDeployment.getCurrent().ifPresent((deployment) -> {
				deployment.getTemplate().requireSecret("test.generated", SecretSource.GENERATED_KEY, "A test key");
				deployment.getTemplate().requireSecret(provided, SecretSource.PROVIDED, "A test app secret");
			});
		}

		@Override
		protected ManagedObject getManagedObject() throws Throwable {
			return this;
		}

		@Override
		public Object getObject() throws Throwable {
			return "needs secrets";
		}
	}

	public static class ReadSection {

		private static volatile String generated;

		private static volatile String provided;

		public void service(@Parameter String ignore, Secrets secrets, String needsSecrets) {
			generated = secrets.getSecret("test.generated").reveal();
			provided = secrets.getSecret(NeedsSecretsManagedObjectSource.provided).reveal();
		}
	}

	static CompileOfficeFloor compiler() {
		CompileOfficeFloor compiler = new CompileOfficeFloor();
		compiler.office((context) -> {
			context.getOfficeArchitect()
					.addOfficeManagedObjectSource("SECRETS", SecretsManagedObjectSource.class.getName())
					.addOfficeManagedObject("SECRETS", ManagedObjectScope.THREAD);
			OfficeManagedObjectSource needs = context.getOfficeArchitect()
					.addOfficeManagedObjectSource("NEEDS", NeedsSecretsManagedObjectSource.class.getName());
			needs.addOfficeManagedObject("NEEDS", ManagedObjectScope.THREAD);
			context.addSection("SECTION", ReadSection.class);
		});
		return compiler;
	}

	@Test
	public void describesAccessWhileCompiling() throws Exception {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null);
		AwsDeployment.setCurrent(collect);
		try {
			compiler().compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}
		CloudFormationTemplate template = collect.getTemplate();
		assertEquals(SecretsManagedObjectSource.DEFAULT_PATH, template.getSecretsPath());
		assertEquals(1, template.getStatements().size());
		assertEquals(List.of("ssm:GetParameter"), template.getStatements().get(0).getActions());
		assertEquals(CloudFormationTemplate.sub(
				"arn:${AWS::Partition}:ssm:${AWS::Region}:${AWS::AccountId}:parameter/officecloud/${AWS::StackName}/*"),
				template.getStatements().get(0).getResource(), "Only the application's secrets");
		assertEquals(List.of("test.generated", "test.provided"),
				template.getSecrets().stream().map(CloudFormationTemplate.SecretRequirement::getName).toList());
	}

	@UsesAwsEmulatorTest
	public void writtenBeforeStarting() throws Throwable {
		try (OfficeFloor officeFloor = compiler().compileAndOpenOfficeFloor()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.service", "go");
		}
		assertEquals(32, Base64.getDecoder().decode(ReadSection.generated).length, "Generated 32 byte key");
		assertEquals("given-by-the-developer", ReadSection.provided);

		// Stored as secure strings
		try (SsmClient ssm = emulator.client(SsmClient.builder())) {
			assertEquals(ParameterType.SECURE_STRING,
					ssm.getParameter((request) -> request.name("/officecloud/" + emulator.getApplication() + "/test.generated")).parameter().type());
		}

		// Kept on a later start, not made again
		String first = ReadSection.generated;
		try (OfficeFloor officeFloor = compiler().compileAndOpenOfficeFloor()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.service", "again");
		}
		assertEquals(first, ReadSection.generated, "Generated once and kept");
		assertNotEquals(first, ReadSection.provided);
	}


}
