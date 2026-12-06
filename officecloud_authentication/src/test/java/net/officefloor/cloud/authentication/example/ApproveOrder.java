package net.officefloor.cloud.authentication.example;

import net.officefloor.web.security.HttpAccess;

/**
 * A step only an administrator may run, shown by the component's guide.
 *
 * @author Daniel Sagenschneider
 */
// START SNIPPET: admin
public class ApproveOrder {

	@HttpAccess(ifRole = "admin") // answers 401 unless signed in, and 403 without the role
	public void approve() {
		// Only a person in the admin role reaches here
	}
}
// END SNIPPET: admin
