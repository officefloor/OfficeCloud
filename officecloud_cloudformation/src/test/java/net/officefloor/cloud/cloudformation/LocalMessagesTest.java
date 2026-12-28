package net.officefloor.cloud.cloudformation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests {@link LocalMessages}.
 *
 * @author Daniel Sagenschneider
 */
public class LocalMessagesTest {

	private static final LocalMessage CODE = new LocalMessage("1", LocalMessage.EMAIL, "ada@example.com", null,
			"Reset your password", 1000, "Code: 123456", null);

	private static final LocalMessage RECEIPT = new LocalMessage("2", LocalMessage.EMAIL, "bob@example.com",
			"shop@example.com", "Your <receipt>", 2000, null, "<p class=\"total\">Thanks</p><script>bad()</script>");

	private static LocalStandInType.Started standIn(LocalMessage... messages) {
		return new LocalStandInType.Started() {
			@Override
			public Map<String, HttpHandler> getRoutes() {
				return Map.of();
			}

			@Override
			public Map<String, String> getEnvironment() {
				return Map.of();
			}

			@Override
			public Optional<Supplier<List<LocalMessage>>> getMessages() {
				return (messages.length == 0) ? LocalStandInType.Started.super.getMessages()
						: Optional.of(() -> List.of(messages));
			}
		};
	}

	@Test
	public void noneCaught() {
		assertFalse(new LocalMessages(List.of(standIn())).isCaught(), "No stand in catches messages");
	}

	@Test
	public void everyStandInsMessagesNewestFirst() throws Exception {
		LocalMessages messages = new LocalMessages(List.of(standIn(CODE), standIn(), standIn(RECEIPT)));
		assertTrue(messages.isCaught());
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext(LocalMessages.PATH, messages);
		server.start();
		try {
			String origin = "http://127.0.0.1:" + server.getAddress().getPort();

			// As JSON, leaving out what a message does not have
			JsonNode list = new ObjectMapper().readTree(get(origin + LocalMessages.LIST, 200)).path("messages");
			assertEquals(2, list.size());
			assertEquals("Your <receipt>", list.get(0).path("subject").asString());
			assertEquals("email", list.get(0).path("kind").asString());
			assertEquals(2000, list.get(0).path("sent").asLong());
			assertFalse(list.get(0).has("text"));
			assertEquals("Code: 123456", list.get(1).path("text").asString());
			assertFalse(list.get(1).has("from"));

			// As a page, with HTML only in a frame where nothing runs
			String page = get(origin + LocalMessages.PATH, 200);
			assertTrue(page.contains("Nobody received them"), page);
			assertTrue(page.contains("<h2>Your &lt;receipt&gt;</h2>"), page);
			assertTrue(page.contains("<iframe sandbox=\"\""), page);
			assertFalse(page.contains("<script>"), page);
			get(origin + LocalMessages.PATH + "other", 404);
		} finally {
			server.stop(0);
		}
	}

	@Test
	public void contentNeverInToString() {
		assertFalse(CODE.toString().contains("123456"));
	}

	private static String get(String address, int status) throws Exception {
		HttpResponse<String> response = HttpClient.newHttpClient()
				.send(HttpRequest.newBuilder(URI.create(address)).build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(status, response.statusCode());
		return response.body();
	}

}
