package net.officefloor.cloud.cognito.example;

import net.officefloor.cloud.cognito.CognitoClaims;
import net.officefloor.plugin.variable.Out;
import net.officefloor.web.security.HttpAccess;

/**
 * A step filling in what is known of the person signed in, shown by the
 * component's guide.
 *
 * @author Daniel Sagenschneider
 */
// START SNIPPET: person
public class PrepareMyContact {

	/**
	 * How to reach the person, each <code>null</code> when to be asked for.
	 */
	public record Contact(String name, String email, String phone) {
	}

	@HttpAccess
	public void prepare(CognitoClaims user, Out<Contact> contactOut) {
		contactOut.set(new Contact(user.getName(), user.getEmail(), user.getPhone()));
	}
}
// END SNIPPET: person
