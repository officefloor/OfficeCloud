package net.officefloor.cloud.ses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.email.Email;
import net.officefloor.cloud.email.EmailSender;
import net.officefloor.cloud.ses.test.EmailExtension;
import net.officefloor.cloud.ses.test.ReceivedEmail;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.test.managedobject.ManagedObjectLoaderUtil;
import net.officefloor.compile.test.managedobject.ManagedObjectTypeBuilder;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import java.util.Set;
import java.util.Map;
import java.util.List;

/**
 * Tests the {@link EmailSenderManagedObjectSource}.
 *
 * @author Daniel Sagenschneider
 */
public class EmailSenderManagedObjectSourceTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final EmailExtension email = new EmailExtension(emulator, "example.com");

	@Test
	public void specification() {
		ManagedObjectLoaderUtil.validateSpecification(EmailSenderManagedObjectSource.class,
				EmailSenderManagedObjectSource.PROPERTY_FROM, "From address");
	}

	@Test
	public void type() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(EmailSender.class);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, EmailSenderManagedObjectSource.class,
				EmailSenderManagedObjectSource.PROPERTY_FROM, "app@example.com");
	}

	@UsesAwsEmulatorTest
	public void sendFromFunction() throws Throwable {
		CompileOfficeFloor compiler = new CompileOfficeFloor();
		compiler.office((context) -> {
			OfficeManagedObjectSource mos = context.getOfficeArchitect()
					.addOfficeManagedObjectSource("EMAIL", EmailSenderManagedObjectSource.class.getName());
			mos.addProperty(EmailSenderManagedObjectSource.PROPERTY_FROM, "app@example.com");
			email.configure(mos);
			mos.addOfficeManagedObject("EMAIL", ManagedObjectScope.THREAD);
			context.addSection("SECTION", SendSection.class);
		});
		try (OfficeFloor officeFloor = compiler.compileAndOpenOfficeFloor()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.service", null);
		}
		ReceivedEmail received = email.waitForInbox("function@example.com", 1).get(0);
		assertEquals("From a function", received.getSubject());
		assertEquals("Sent by an OfficeFloor function", received.getText());
	}

	@Test
	public void describesSesWhileCompiling() throws Exception {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null); // only collect, no AWS
		AwsDeployment.setCurrent(collect);
		try {
			CompileOfficeFloor compiler = new CompileOfficeFloor();
			compiler.office((context) -> {
				OfficeManagedObjectSource mos = context.getOfficeArchitect()
						.addOfficeManagedObjectSource("EMAIL", EmailSenderManagedObjectSource.class.getName());
				mos.addProperty(EmailSenderManagedObjectSource.PROPERTY_FROM, "Example <No-Reply@Example.org>");
				mos.addProperty(EmailSenderManagedObjectSource.PROPERTY_ROUTE53, "true");
				mos.addOfficeManagedObject("EMAIL", ManagedObjectScope.THREAD);
				context.addSection("SECTION", SendSection.class);
			});
			compiler.compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}
		CloudFormationTemplate template = collect.getTemplate();
		CloudFormationTemplate.Resource identity = template.getResources().get("EmailIdentityExampleOrg");
		assertEquals("AWS::SES::EmailIdentity", identity.getType());
		assertEquals(Map.of("EmailIdentity", "example.org"), identity.getProperties());
		assertEquals(1, template.getStatements().size(), "Send only");
		assertEquals(List.of("ses:SendEmail"), template.getStatements().get(0).getActions());
		assertEquals(CloudFormationTemplate.sub(
				"arn:${AWS::Partition}:ses:${AWS::Region}:${AWS::AccountId}:identity/example.org"),
				template.getStatements().get(0).getResource(), "From this identity only");
		assertEquals(Set.of("ses-suppression", "ses-dkim:example.org"), template.getAfterDeployments().keySet());
		assertEquals(Set.of("ses-mailbox"), template.getLocalStandIns().keySet(), "Caught when run locally");
	}

	@Test
	public void publishesDkimForTheApplicationsOwnDomain() throws Exception {
		// The hosting keeps own-shop.org, in src/test/resources, so its zone is in Route 53
		assertEquals(Set.of("ses-suppression", "ses-dkim:own-shop.org"),
				describeFrom("Shop <hello@Own-Shop.org>").getAfterDeployments().keySet());
		assertEquals(Set.of("ses-suppression"),
				describeFrom("Shop <hello@elsewhere.org>").getAfterDeployments().keySet(), "Not in Route 53");
	}

	private static CloudFormationTemplate describeFrom(String from) throws Exception {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null); // only collect, no AWS
		AwsDeployment.setCurrent(collect);
		try {
			CompileOfficeFloor compiler = new CompileOfficeFloor();
			compiler.office((context) -> {
				OfficeManagedObjectSource mos = context.getOfficeArchitect()
						.addOfficeManagedObjectSource("EMAIL", EmailSenderManagedObjectSource.class.getName());
				mos.addProperty(EmailSenderManagedObjectSource.PROPERTY_FROM, from);
				mos.addOfficeManagedObject("EMAIL", ManagedObjectScope.THREAD);
				context.addSection("SECTION", SendSection.class);
			});
			compiler.compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}
		return collect.getTemplate();
	}

	@Test
	public void describesVerifiedAddressWhileCompiling() throws Exception {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null); // only collect, no AWS
		AwsDeployment.setCurrent(collect);
		try {
			CompileOfficeFloor compiler = new CompileOfficeFloor();
			compiler.office((context) -> {
				OfficeManagedObjectSource mos = context.getOfficeArchitect()
						.addOfficeManagedObjectSource("EMAIL", EmailSenderManagedObjectSource.class.getName());
				mos.addProperty(EmailSenderManagedObjectSource.PROPERTY_FROM, "Check <Me@Example.ORG>");
				mos.addProperty(EmailSenderManagedObjectSource.PROPERTY_VERIFY, "address");
				mos.addOfficeManagedObject("EMAIL", ManagedObjectScope.THREAD);
				context.addSection("SECTION", SendSection.class);
			});
			compiler.compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}
		CloudFormationTemplate template = collect.getTemplate();
		assertTrue(template.getResources().isEmpty(), "Address verified outside the stacks, so kept when removed");
		assertEquals(CloudFormationTemplate.sub(
				"arn:${AWS::Partition}:ses:${AWS::Region}:${AWS::AccountId}:identity/Me@example.org"),
				template.getStatements().get(0).getResource(), "From this address only");
		assertEquals(Set.of("ses-suppression", "ses-address:Me@example.org"), template.getAfterDeployments().keySet());
		assertEquals("Me@example.org", SesEmailDeployment.addressOf("Me@Example.ORG"));
	}

	public static class SendSection {
		public void service(EmailSender sender) {
			sender.send(Email.builder().to("function@example.com").subject("From a function")
					.text("Sent by an OfficeFloor function").build());
		}
	}

}
