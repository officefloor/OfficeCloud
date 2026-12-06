package net.officefloor.cloud.dynamodb.example;

import net.officefloor.plugin.variable.Val;
import net.officefloor.web.ObjectResponse;

/**
 * Responds with the order.
 *
 * @author Daniel Sagenschneider
 */
public class RespondWithOrder {

	public void respond(@Val Order order, ObjectResponse<Order> response) {
		response.send(order);
	}
}
