package net.officefloor.cloud.email;

/**
 * The email could not be sent. The message never contains the email's content.
 *
 * @author Daniel Sagenschneider
 */
public class EmailException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/**
	 * Instantiate.
	 *
	 * @param message Reason.
	 * @param cause   Cause. May be <code>null</code>.
	 */
	public EmailException(String message, Throwable cause) {
		super(message, cause);
	}

}
