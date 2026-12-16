package net.officefloor.cloud.database.example;

import net.officefloor.plugin.variable.Val;
import net.officefloor.web.ObjectResponse;

/**
 * Responds with the customer.
 *
 * @author Daniel Sagenschneider
 */
public class RespondWithCustomer {

	public void respond(@Val Customer customer, ObjectResponse<Customer> response) {
		response.send(customer);
	}
}
