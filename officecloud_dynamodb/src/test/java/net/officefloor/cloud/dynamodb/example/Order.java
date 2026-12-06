package net.officefloor.cloud.dynamodb.example;

// START SNIPPET: order
import java.util.Map;

/**
 * An order, kept as text fields.
 */
public class Order {

	public String status;

	public String total;

	public static Order from(Map<String, String> values) {
		Order order = new Order();
		order.status = values.get("status");
		order.total = values.get("total");
		return order;
	}

	public Map<String, String> toValues() {
		return Map.of("status", this.status, "total", this.total);
	}
}
// END SNIPPET: order
