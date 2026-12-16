package net.officefloor.cloud.database.example;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers <code>404</code> for a customer that is not kept.
 *
 * @author Daniel Sagenschneider
 */
public class HandleCustomerNotFound {

	public void handle(ServerHttpConnection connection) {
		connection.getResponse().setStatus(HttpStatus.NOT_FOUND);
	}
}
