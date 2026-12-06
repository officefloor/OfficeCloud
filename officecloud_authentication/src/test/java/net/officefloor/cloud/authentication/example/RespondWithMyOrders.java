package net.officefloor.cloud.authentication.example;

import net.officefloor.plugin.variable.Val;
import net.officefloor.web.ObjectResponse;

/**
 * Responds with the signed in person's orders.
 *
 * @author Daniel Sagenschneider
 */
public class RespondWithMyOrders {

	public void respond(@Val MyOrders orders, ObjectResponse<MyOrders> response) {
		response.send(orders);
	}
}
