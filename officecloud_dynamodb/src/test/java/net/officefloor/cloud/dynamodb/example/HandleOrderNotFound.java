package net.officefloor.cloud.dynamodb.example;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers <code>404</code> for an order that is not kept.
 *
 * @author Daniel Sagenschneider
 */
public class HandleOrderNotFound {

	public void handle(ServerHttpConnection connection) {
		connection.getResponse().setStatus(HttpStatus.NOT_FOUND);
	}
}
