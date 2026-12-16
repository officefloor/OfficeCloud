package net.officefloor.cloud.database.example;

import java.util.UUID;

/**
 * No customer has the id.
 *
 * @author Daniel Sagenschneider
 */
public class CustomerNotFoundException extends Exception {

	private static final long serialVersionUID = 1L;

	/**
	 * Reads the id, as one not in the form of a UUID names no customer.
	 *
	 * @param id Id from the path.
	 * @return {@link UUID}.
	 * @throws CustomerNotFoundException If not a UUID.
	 */
	public static UUID parse(String id) throws CustomerNotFoundException {
		try {
			return UUID.fromString(id);
		} catch (IllegalArgumentException ex) {
			throw new CustomerNotFoundException();
		}
	}

	public CustomerNotFoundException() {
		super("No such customer");
	}
}
