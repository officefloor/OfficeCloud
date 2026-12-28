package net.officefloor.cloud.cognito.example;

import net.officefloor.cloud.cognito.CognitoSessions;
import net.officefloor.cloud.cognito.CognitoSessions.Removal;
import net.officefloor.cloud.cognito.NotPermittedException;
import net.officefloor.server.http.HttpException;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.web.HttpPathParameter;
import net.officefloor.web.security.HttpAccess;
import net.officefloor.web.security.HttpAccessControl;

/**
 * A step deleting a person, shown by the component's guide.
 *
 * @author Daniel Sagenschneider
 */
// START SNIPPET: remove
public class RemoveMember {

	@HttpAccess(ifRole = "admin")
	public void remove(@HttpPathParameter("username") String username, HttpAccessControl caller,
			CognitoSessions sessions) throws NotPermittedException {

		// The account, and their sign ins on every device
		Removal removal = sessions.removePerson(caller, username);
		if (removal == Removal.YOURSELF) {
			throw new HttpException(HttpStatus.CONFLICT);
		}

		// Then what the application keeps of them, also when NOT_FOUND, so
		// trying again finishes one that stopped part way
	}
}
// END SNIPPET: remove
