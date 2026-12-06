package net.officefloor.cloud.dynamodb.example;

// START SNIPPET: save
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.plugin.variable.Val;
import net.officefloor.web.HttpPathParameter;

/**
 * Saves an order, replacing what was kept.
 */
public class SaveOrder {

	public void save(@HttpPathParameter("id") String id, @Val Order order, KeyValueStore store) {
		store.put("order-" + id, order.toValues(), null); // null: kept until deleted
	}
}
// END SNIPPET: save
