package net.officefloor.cloud.dynamodb.example;

/**
 * No order has the id.
 *
 * @author Daniel Sagenschneider
 */
public class OrderNotFoundException extends Exception {

	private static final long serialVersionUID = 1L;

	public OrderNotFoundException() {
		super("No such order");
	}
}
