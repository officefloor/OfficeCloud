package net.officefloor.cloud.dynamodb.example;

// START SNIPPET: load
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.plugin.variable.Out;
import net.officefloor.web.HttpPathParameter;

/**
 * Loads an order by its id.
 */
public class LoadOrder {

	public void load(@HttpPathParameter("id") String id, KeyValueStore store, Out<Order> orderOut)
			throws OrderNotFoundException {
		Order order = store.get("order-" + id).map(Order::from).orElseThrow(OrderNotFoundException::new);
		orderOut.set(order);
	}
}
// END SNIPPET: load
