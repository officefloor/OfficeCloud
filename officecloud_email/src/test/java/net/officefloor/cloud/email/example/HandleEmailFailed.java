package net.officefloor.cloud.email.example;

// START SNIPPET: failed
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers 502 when the email could not be sent, so the page says so.
 */
public class HandleEmailFailed {

	public void handle(ServerHttpConnection connection) {
		connection.getResponse().setStatus(HttpStatus.BAD_GATEWAY);
	}
}
// END SNIPPET: failed
