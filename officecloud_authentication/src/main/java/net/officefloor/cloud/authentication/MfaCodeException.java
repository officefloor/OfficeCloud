package net.officefloor.cloud.authentication;

/**
 * The authenticator code was wrong. The user may try again while the sign in
 * lasts.
 *
 * @author Daniel Sagenschneider
 */
public class MfaCodeException extends LoginFailedException {

	private static final long serialVersionUID = 1L;

	/**
	 * Message for a wrong code.
	 */
	public static final String INCORRECT_CODE = "Incorrect code";

	/**
	 * Instantiate.
	 *
	 * @param cause Cause.
	 */
	public MfaCodeException(Throwable cause) {
		super(INCORRECT_CODE, cause);
	}

}
