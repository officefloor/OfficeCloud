package net.officefloor.cloud.authentication;

/**
 * The new password is not acceptable, such as too short or used before.
 *
 * @author Daniel Sagenschneider
 */
public class PasswordException extends LoginFailedException {

	private static final long serialVersionUID = 1L;

	/**
	 * Message for a password that is not acceptable.
	 */
	public static final String PASSWORD_NOT_ACCEPTED = "Password must be at least "
			+ CognitoUserPoolSettings.MINIMUM_PASSWORD_LENGTH + " characters, without spaces, and not one used before";

	/**
	 * Instantiate.
	 *
	 * @param cause Cause.
	 */
	public PasswordException(Throwable cause) {
		super(PASSWORD_NOT_ACCEPTED, cause);
	}

}
