package net.officefloor.cloud.authentication;

/**
 * Signing in failed. The message never contains the password or a token.
 *
 * @author Daniel Sagenschneider
 */
public class LoginFailedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/**
	 * Instantiate.
	 *
	 * @param message Reason, safe to show the user.
	 * @param cause   Cause.
	 */
	public LoginFailedException(String message, Throwable cause) {
		super(message, cause);
	}

}
