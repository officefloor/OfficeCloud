package net.officefloor.cloud.dynamodb.example;

// START SNIPPET: order
import java.util.Map;

/**
 * An order, kept as text fields.
 */
public class Order {

	/**
	 * Delivery of an order kept before <code>delivery</code> was added.
	 */
	public static final String DEFAULT_DELIVERY = "standard";

	public String status;

	public String total;

	public String delivery = DEFAULT_DELIVERY;

	public static Order from(Map<String, String> values) {
		Order order = new Order();
		order.status = values.get("status");
		order.total = values.get("total");
		// START SNIPPET: default
		// Added after the first release, so an order kept before has none
		order.delivery = values.getOrDefault("delivery", DEFAULT_DELIVERY);
		// END SNIPPET: default
		return order;
	}

	public Map<String, String> toValues() {
		return Map.of("status", this.status, "total", this.total, "delivery", this.delivery);
	}
}
// END SNIPPET: order
