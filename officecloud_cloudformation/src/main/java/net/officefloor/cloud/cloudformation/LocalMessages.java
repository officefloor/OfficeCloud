package net.officefloor.cloud.cloudformation;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Every message the application sent people while running locally, of any
 * kind, caught by its stand ins, newest first.
 * <p>
 * Served on the application's own origin: at {@link #PATH} as a page for a
 * developer, and at {@link #LIST} as JSON for a tool showing them. Never used
 * once deployed to AWS.
 *
 * @author Daniel Sagenschneider
 */
public class LocalMessages implements HttpHandler {

	/**
	 * Path the messages are shown at.
	 */
	public static final String PATH = "/.local/messages/";

	/**
	 * Path of the messages as JSON: <code>{"messages":[...]}</code>, each with
	 * what {@link LocalMessage} has, leaving out what it does not.
	 */
	public static final String LIST = PATH + "list.json";

	private static final ObjectMapper mapper = new ObjectMapper();

	private final List<Supplier<List<LocalMessage>>> sources = new ArrayList<>();

	/**
	 * Instantiate.
	 *
	 * @param standIns Stand ins started for the run.
	 */
	public LocalMessages(List<LocalStandInType.Started> standIns) {
		for (LocalStandInType.Started standIn : standIns) {
			standIn.getMessages().ifPresent(this.sources::add);
		}
	}

	/**
	 * Indicates whether the application can send messages.
	 *
	 * @return <code>true</code> if a stand in catches them.
	 */
	public boolean isCaught() {
		return !this.sources.isEmpty();
	}

	/**
	 * Obtains the messages sent so far, newest first.
	 *
	 * @return {@link LocalMessage} instances.
	 */
	public List<LocalMessage> getMessages() {
		List<LocalMessage> messages = new ArrayList<>();
		for (Supplier<List<LocalMessage>> source : this.sources) {
			messages.addAll(source.get());
		}
		messages.sort(Comparator.comparingLong(LocalMessage::sent).reversed());
		return messages;
	}

	/*
	 * =================== HttpHandler =======================
	 */

	@Override
	public void handle(HttpExchange exchange) throws IOException {
		String request = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
		if (("GET " + LIST).equals(request)) {
			List<Map<String, Object>> list = this.getMessages().stream().map(LocalMessages::describe).toList();
			send(exchange, 200, "application/json", mapper.writeValueAsString(Map.of("messages", list)));
		} else if (("GET " + PATH).equals(request)) {
			send(exchange, 200, "text/html; charset=utf-8", page(this.getMessages()));
		} else {
			send(exchange, 404, "text/plain", "Not found");
		}
	}

	private static Map<String, Object> describe(LocalMessage message) {
		Map<String, Object> described = new LinkedHashMap<>();
		described.put("id", message.id());
		described.put("kind", message.kind());
		described.put("to", message.to());
		described.put("from", message.from());
		described.put("subject", message.subject());
		described.put("sent", message.sent());
		described.put("text", message.text());
		described.put("html", message.html());
		described.values().removeIf((value) -> value == null);
		return described;
	}

	/**
	 * Writes the page of the messages. HTML is shown in a sandboxed frame, so
	 * nothing in it runs or reaches the application.
	 */
	static String page(List<LocalMessage> messages) {
		StringBuilder html = new StringBuilder();
		html.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
				.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
				.append("<title>Messages</title></head><body><h1>Messages</h1>")
				.append("<p>These were caught on this computer. Nobody received them.</p>");
		if (messages.isEmpty()) {
			html.append("<p>No message has been sent yet.</p>");
		}
		for (LocalMessage message : messages) {
			html.append("<article><h2>").append(escape((message.subject() == null) ? message.kind() : message.subject()))
					.append("</h2><p>To ").append(escape(message.to())).append("</p>");
			if (message.html() != null) {
				html.append("<iframe sandbox=\"\" title=\"Message\" width=\"100%\" height=\"400\" srcdoc=\"")
						.append(escape(message.html())).append("\"></iframe>");
			} else {
				html.append("<pre>").append(escape(message.text())).append("</pre>");
			}
			html.append("</article>");
		}
		return html.append("</body></html>").toString();
	}

	private static String escape(String text) {
		return (text == null) ? ""
				: text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
						.replace("'", "&#39;");
	}

	private static void send(HttpExchange exchange, int status, String contentType, String content)
			throws IOException {
		byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", contentType);
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.sendResponseHeaders(status, bytes.length);
		try (OutputStream output = exchange.getResponseBody()) {
			output.write(bytes);
		}
	}

}
