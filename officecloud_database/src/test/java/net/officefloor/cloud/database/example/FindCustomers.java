package net.officefloor.cloud.database.example;

// START SNIPPET: find
import java.util.List;

import jakarta.persistence.EntityManager;
import net.officefloor.web.HttpQueryParameter;
import net.officefloor.web.ObjectResponse;

/**
 * Finds the customers whose name starts with the text asked for.
 */
public class FindCustomers {

	public void find(@HttpQueryParameter("name") String name, EntityManager entityManager,
			ObjectResponse<List<Customer>> response) {
		List<Customer> customers = entityManager
				.createQuery("SELECT c FROM Customer c WHERE c.name LIKE :name ORDER BY c.name", Customer.class)
				.setParameter("name", name + "%").setMaxResults(50).getResultList();
		response.send(customers);
	}
}
// END SNIPPET: find
