package net.officefloor.cloud.lambda.example;

// START SNIPPET: greeting
import net.officefloor.web.ObjectResponse;

/**
 * Answers <code>GET /api/greeting</code>.
 */
public class GreetingApi {

	public static class Greeting {
		public String message;

		public Greeting(String message) {
			this.message = message;
		}
	}

	public void greeting(ObjectResponse<Greeting> response) {
		response.send(new Greeting("Hello"));
	}
}
// END SNIPPET: greeting
