package net.officefloor.cloud.ses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.email.Email;
import net.officefloor.cloud.email.EmailException;
import net.officefloor.cloud.ses.test.EmailExtension;
import net.officefloor.cloud.ses.test.ReceivedEmail;

/**
 * Tests the {@link SesEmailSender} against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class SesEmailSenderTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final EmailExtension email = new EmailExtension(emulator, "example.com");

	private static SesEmailSender sender() {
		return new SesEmailSender(email.getSesClient(), "app@example.com", null);
	}

	@UsesAwsEmulatorTest
	public void sendTextAndHtml() {
		String messageId = sender().send(Email.builder().to("text-html@example.com").subject("Welcome ✓ café")
				.text("Hello, you are signed up. Café ✓").html("<p>Hello, <b>signed up</b> ✓</p>").build());
		assertNotNull(messageId);

		ReceivedEmail received = email.waitForInbox("text-html@example.com", 1).get(0);
		assertTrue(received.getFrom().contains("app@example.com"), received.getFrom());
		assertEquals("Welcome ✓ café", received.getSubject());
		assertEquals("Hello, you are signed up. Café ✓", received.getText());
		assertEquals("<p>Hello, <b>signed up</b> ✓</p>", received.getHtml());
		assertNotNull(received.getHeader("DKIM-Signature"), "Signed with the domain's DKIM key");
	}

	@UsesAwsEmulatorTest
	public void sendTextOnly() {
		sender().send(Email.builder().to("text@example.com").subject("Text").text("Only text").build());
		ReceivedEmail received = email.waitForInbox("text@example.com", 1).get(0);
		assertEquals("Only text", received.getText());
		assertNull(received.getHtml());
	}

	@UsesAwsEmulatorTest
	public void copiesAndReplyTo() {
		sender().send(Email.builder().to("main@example.com").cc("copy@example.com").bcc("hidden@example.com")
				.replyTo("support@example.com").subject("Copies").text("Body").build());
		ReceivedEmail received = email.waitForInbox("main@example.com", 1).get(0);
		assertTrue(received.getCc().contains("copy@example.com"));
		assertTrue(received.getReplyTo().contains("support@example.com"));
		assertFalse(received.getRaw().contains("hidden@example.com"), "Blind copies not shown");
	}

	@UsesAwsEmulatorTest
	public void sandboxOnlySendsToVerified() {
		EmailException ex = assertThrows(EmailException.class, () -> sender()
				.send(Email.builder().to("someone@not-verified.example").subject("S").text("Secret body").build()));
		assertFalse(ex.getMessage().contains("Secret body"), "Never shows the content");
	}

	@UsesAwsEmulatorTest
	public void unverifiedSenderRefused() {
		SesEmailSender unverified = new SesEmailSender(email.getSesClient(), "app@not-verified.example", null);
		assertThrows(EmailException.class,
				() -> unverified.send(Email.builder().to("x@example.com").subject("S").text("T").build()));
	}

	@UsesAwsEmulatorTest
	public void inboxOnlyForAddress() {
		sender().send(Email.builder().to("first@example.com").subject("One").text("1").build());
		sender().send(Email.builder().to("first@example.com").subject("Two").text("2").build());
		List<ReceivedEmail> inbox = email.waitForInbox("first@example.com", 2);
		assertEquals(List.of("One", "Two"), inbox.stream().map(ReceivedEmail::getSubject).sorted().toList());
		assertTrue(email.inbox("nobody@example.com").isEmpty());
	}

}
