package net.officefloor.cloud.authentication.example;

import java.util.List;

/**
 * Orders of the signed in person.
 *
 * @author Daniel Sagenschneider
 */
public record MyOrders(String owner, List<String> orders) {
}
