package net.officefloor.cloud.email;

/**
 * Sends email. Inject into OfficeFloor functions.
 *
 * @author Daniel Sagenschneider
 */
public interface EmailSender {

	/**
	 * Sends the email, from the application's configured address.
	 *
	 * @param email {@link Email}.
	 * @return Identifier of the sent message.
	 * @throws EmailException If the email cannot be sent.
	 */
	String send(Email email) throws EmailException;

}
