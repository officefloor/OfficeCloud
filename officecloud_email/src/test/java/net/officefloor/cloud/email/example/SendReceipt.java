package net.officefloor.cloud.email.example;

// START SNIPPET: send
import net.officefloor.cloud.email.Email;
import net.officefloor.cloud.email.EmailException;
import net.officefloor.cloud.email.EmailSender;
import net.officefloor.web.HttpObject;

/**
 * Emails a receipt.
 */
public class SendReceipt {

	@HttpObject
	public static class ReceiptRequest {
		public String email;
		public String total;
	}

	public void send(ReceiptRequest request, EmailSender sender) throws EmailException {
		sender.send(Email.builder().to(request.email).subject("Your receipt")
				.text("Thank you for your order of " + request.total + ".").build());
	}
}
// END SNIPPET: send
