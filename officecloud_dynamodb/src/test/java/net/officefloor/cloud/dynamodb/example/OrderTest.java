package net.officefloor.cloud.dynamodb.example;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests the guide's {@link Order} reads an entry kept before a field was added,
 * as the guide says a change must.
 *
 * @author Daniel Sagenschneider
 */
public class OrderTest {

	/**
	 * Ensures an order kept before <code>delivery</code> was added is read with
	 * its default.
	 */
	@Test
	public void keptBeforeFieldAdded() {
		Order order = Order.from(Map.of("status", "paid", "total", "12.50"));
		assertEquals("paid", order.status, "status");
		assertEquals("12.50", order.total, "total");
		assertEquals(Order.DEFAULT_DELIVERY, order.delivery, "delivery defaulted");
		assertEquals(Map.of("status", "paid", "total", "12.50", "delivery", Order.DEFAULT_DELIVERY),
				order.toValues(), "saved again with the field added");
	}

	/**
	 * Ensures an order kept with <code>delivery</code> keeps it.
	 */
	@Test
	public void keptWithField() {
		Map<String, String> values = Map.of("status", "sent", "total", "40.00", "delivery", "express");
		Order order = Order.from(values);
		assertEquals("express", order.delivery, "delivery");
		assertEquals(values, order.toValues(), "saved again unchanged");
	}

}
