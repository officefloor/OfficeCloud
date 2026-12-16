package net.officefloor.cloud.dynamodb.example;

import net.officefloor.plugin.variable.Out;
import net.officefloor.web.HttpObject;

/**
 * Makes an order from the request's body.
 *
 * @author Daniel Sagenschneider
 */
public class ApplyOrder {

	@HttpObject
	public static class OrderRequest {
		public String status;
		public String total;

		public String delivery;
	}

	public void apply(OrderRequest request, Out<Order> orderOut) {
		Order order = new Order();
		order.status = request.status;
		order.total = request.total;
		if (request.delivery != null) {
			order.delivery = request.delivery;
		}
		orderOut.set(order);
	}
}
