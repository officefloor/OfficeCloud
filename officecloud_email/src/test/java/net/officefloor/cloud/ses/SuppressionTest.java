package net.officefloor.cloud.ses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.email.Email;
import net.officefloor.cloud.ses.test.EmailExtension;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.BadRequestException;
import software.amazon.awssdk.services.sesv2.model.NotFoundException;
import software.amazon.awssdk.services.sesv2.model.SuppressedDestination;
import software.amazon.awssdk.services.sesv2.model.SuppressionListReason;

/**
 * Tests the account level suppression list, against AWS Emulator, with SES's
 * mailbox simulator producing the bounces and complaints.
 *
 * @author Daniel Sagenschneider
 */
public class SuppressionTest {

	private static final String BOUNCE = "bounce@simulator.amazonses.com";

	private static final String COMPLAINT = "complaint@simulator.amazonses.com";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final EmailExtension email = new EmailExtension(emulator, "example.com");

	private static SesEmailSender sender() {
		return new SesEmailSender(email.getSesClient(), "app@example.com", null);
	}

	private static SuppressedDestination suppressed(String address) throws InterruptedException {
		SesV2Client ses = email.getSesClient();
		long end = System.currentTimeMillis() + 10_000;
		while (true) {
			try {
				return ses.getSuppressedDestination((request) -> request.emailAddress(address)).suppressedDestination();
			} catch (NotFoundException ex) {
				if (System.currentTimeMillis() > end) {
					throw ex;
				}
				Thread.sleep(200);
			}
		}
	}

	@UsesAwsEmulatorTest
	public void accountSuppressesBouncesAndComplaints() {
		assertEquals(Set.of(SuppressionListReason.BOUNCE, SuppressionListReason.COMPLAINT), Set.copyOf(
				email.getSesClient().getAccount((request) -> {
				}).suppressionAttributes().suppressedReasons()));
	}

	@UsesAwsEmulatorTest
	public void bounceIsSuppressed() throws Exception {
		sender().send(Email.builder().to(BOUNCE).subject("Bounce").text("Bounces").build());
		SuppressedDestination entry = suppressed(BOUNCE);
		assertEquals(SuppressionListReason.BOUNCE, entry.reason());
		assertNotNull(entry.lastUpdateTime());
	}

	@UsesAwsEmulatorTest
	public void complaintIsSuppressed() throws Exception {
		sender().send(Email.builder().to(COMPLAINT).subject("Complaint").text("Complained about").build());
		assertEquals(SuppressionListReason.COMPLAINT, suppressed(COMPLAINT).reason());
	}

	@UsesAwsEmulatorTest
	public void suppressedAddressNotMailedAgain() throws Exception {
		String address = "bounce+again@simulator.amazonses.com";
		sender().send(Email.builder().to(address).subject("First").text("Bounces").build());
		SuppressedDestination first = suppressed(address);

		// Still accepted, but SES does not try the address again, so the entry is
		// not written again by a new bounce
		assertNotNull(sender().send(Email.builder().to(address).subject("Second").text("Not sent").build()));
		Thread.sleep(500);
		SuppressedDestination after = suppressed(address);
		assertEquals(first.lastUpdateTime(), after.lastUpdateTime(), "Not attempted again");
		assertEquals(first.attributes().messageId(), after.attributes().messageId(),
				"Still the first message's bounce");
	}

	@UsesAwsEmulatorTest
	public void sandboxRefusesListChanges() {
		// As on AWS, the suppression list cannot be changed by hand while in the sandbox
		assertThrows(BadRequestException.class, () -> email.getSesClient().putSuppressedDestination(
				(request) -> request.emailAddress("someone@example.com").reason(SuppressionListReason.BOUNCE)));
	}

	@UsesAwsEmulatorTest
	public void deliverableAddressNotSuppressed() {
		sender().send(Email.builder().to("delivered@example.com").subject("S").text("T").build());
		email.waitForInbox("delivered@example.com", 1);
		assertThrows(NotFoundException.class, () -> email.getSesClient()
				.getSuppressedDestination((request) -> request.emailAddress("delivered@example.com")));
	}

}
