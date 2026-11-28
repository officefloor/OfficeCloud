package net.officefloor.cloud.store;

/**
 * The {@link KeyValueStore} is too busy right now, such as when its capacity
 * is used up. Trying again shortly is likely to work.
 *
 * @author Daniel Sagenschneider
 */
public class StoreBusyException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/**
	 * Instantiate.
	 *
	 * @param cause Cause.
	 */
	public StoreBusyException(Throwable cause) {
		super("Store is busy, try again shortly", cause);
	}

}
