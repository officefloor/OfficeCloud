package net.officefloor.cloud.authentication.example;

import java.util.List;

import net.officefloor.cloud.authentication.CognitoClaims;
import net.officefloor.plugin.variable.Out;
import net.officefloor.web.security.HttpAccess;

/**
 * A step only a signed in person may run, shown by the component's guide.
 *
 * @author Daniel Sagenschneider
 */
// START SNIPPET: step
public class LoadMyOrders {

	@HttpAccess // answers 401 unless signed in
	public void load(CognitoClaims user, Out<MyOrders> ordersOut) {
		// The subject never changes for a person, so keep their data against it
		ordersOut.set(new MyOrders(user.getSubject(), List.of()));
	}
}
// END SNIPPET: step
