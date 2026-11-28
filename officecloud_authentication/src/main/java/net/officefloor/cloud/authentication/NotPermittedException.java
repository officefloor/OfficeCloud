package net.officefloor.cloud.authentication;

/**
 * The signed in user does not have the role needed.
 *
 * @author Daniel Sagenschneider
 */
public class NotPermittedException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/**
	 * Instantiate.
	 *
	 * @param role Role needed.
	 */
	public NotPermittedException(String role) {
		super("Needs role " + role);
	}

}
