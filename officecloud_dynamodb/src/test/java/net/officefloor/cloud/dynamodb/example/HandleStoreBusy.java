package net.officefloor.cloud.dynamodb.example;

// START SNIPPET: busy
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers 503 while the store is busy, so the page asks to try again shortly.
 */
public class HandleStoreBusy {

	public void handle(ServerHttpConnection connection) {
		connection.getResponse().setStatus(HttpStatus.SERVICE_UNAVAILABLE);
	}
}
// END SNIPPET: busy
