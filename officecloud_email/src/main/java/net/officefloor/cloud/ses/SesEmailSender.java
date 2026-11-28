package net.officefloor.cloud.ses;

import net.officefloor.cloud.email.Email;
import net.officefloor.cloud.email.EmailException;
import net.officefloor.cloud.email.EmailSender;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.AccountSuspendedException;
import software.amazon.awssdk.services.sesv2.model.Body;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.MailFromDomainNotVerifiedException;
import software.amazon.awssdk.services.sesv2.model.MessageRejectedException;
import software.amazon.awssdk.services.sesv2.model.SendingPausedException;
import software.amazon.awssdk.services.sesv2.model.TooManyRequestsException;

/**
 * {@link EmailSender} through Amazon SES (version 2 API).
 *
 * @author Daniel Sagenschneider
 */
public class SesEmailSender implements EmailSender {

	/**
	 * Creates {@link Content} in UTF-8.
	 *
	 * @param value Value.
	 * @return {@link Content}.
	 */
	private static Content utf8(String value) {
		return Content.builder().data(value).charset("UTF-8").build();
	}

	private final SesV2Client client;

	private final String from;

	private final String configurationSet;

	/**
	 * Instantiate.
	 *
	 * @param client           {@link SesV2Client}.
	 * @param from             Address sent from. Must be at a verified identity.
	 * @param configurationSet SES configuration set. May be <code>null</code>.
	 */
	public SesEmailSender(SesV2Client client, String from, String configurationSet) {
		this.client = client;
		this.from = from;
		this.configurationSet = configurationSet;
	}

	/*
	 * ====================== EmailSender ========================
	 */

	@Override
	public String send(Email email) throws EmailException {

		// Body
		Body.Builder body = Body.builder();
		if (email.getText() != null) {
			body.text(utf8(email.getText()));
		}
		if (email.getHtml() != null) {
			body.html(utf8(email.getHtml()));
		}
		Body content = body.build();

		// Send
		try {
			return this.client.sendEmail((request) -> {
				request.fromEmailAddress(this.from)
						.destination((destination) -> destination.toAddresses(email.getTo())
								.ccAddresses(email.getCc()).bccAddresses(email.getBcc()))
						.replyToAddresses(email.getReplyTo()).content((message) -> message
								.simple((simple) -> simple.subject(utf8(email.getSubject())).body(content)));
				if (this.configurationSet != null) {
					request.configurationSetName(this.configurationSet);
				}
			}).messageId();
		} catch (MessageRejectedException ex) {
			throw new EmailException("Email rejected by SES. In the SES sandbox, recipients must be verified", ex);
		} catch (MailFromDomainNotVerifiedException ex) {
			throw new EmailException("Sending address is not verified in SES", ex);
		} catch (TooManyRequestsException ex) {
			throw new EmailException("Sending too fast for SES", ex);
		} catch (AccountSuspendedException | SendingPausedException ex) {
			throw new EmailException("Sending is paused for this SES account", ex);
		}
	}

	/*
	 * ======================= Object ===========================
	 */

	@Override
	public String toString() {
		return "SesEmailSender[" + this.from + "]";
	}

}
