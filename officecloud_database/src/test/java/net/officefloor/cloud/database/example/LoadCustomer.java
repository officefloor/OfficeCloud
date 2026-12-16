package net.officefloor.cloud.database.example;

// START SNIPPET: load
import jakarta.persistence.EntityManager;
import net.officefloor.plugin.variable.Out;
import net.officefloor.web.HttpPathParameter;

/**
 * Loads a customer by its id.
 */
public class LoadCustomer {

	public void load(@HttpPathParameter("id") String id, EntityManager entityManager, Out<Customer> customerOut)
			throws CustomerNotFoundException {
		Customer customer = entityManager.find(Customer.class, CustomerNotFoundException.parse(id));
		if (customer == null) {
			throw new CustomerNotFoundException();
		}
		customerOut.set(customer);
	}
}
// END SNIPPET: load
