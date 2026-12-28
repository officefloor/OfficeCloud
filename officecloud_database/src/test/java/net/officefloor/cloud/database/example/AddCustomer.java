package net.officefloor.cloud.database.example;

// START SNIPPET: add
import jakarta.persistence.EntityManager;
import net.officefloor.plugin.variable.Out;
import net.officefloor.web.HttpObject;

/**
 * Adds a customer from the request's body.
 */
public class AddCustomer {

	@HttpObject
	public static class CustomerRequest {
		public String name;
		public String email;
		public boolean newsletter;
	}

	public void add(CustomerRequest request, EntityManager entityManager, Out<Customer> customerOut) {
		Customer customer = new Customer(request.name, request.email, request.newsletter);
		entityManager.persist(customer); // saved when the request ends without failing
		customerOut.set(customer);
	}
}
// END SNIPPET: add
