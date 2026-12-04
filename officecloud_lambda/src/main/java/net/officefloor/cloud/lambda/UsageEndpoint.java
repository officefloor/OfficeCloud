package net.officefloor.cloud.lambda;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import net.officefloor.server.http.HttpHeader;
import net.officefloor.server.http.HttpRequest;
import net.officefloor.server.http.HttpResponse;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * <p>
 * Records how the application's front end is used, writing each event the
 * front end sends as one line of JSON to standard output. On Lambda, the line
 * goes to the function's own log group, kept as long as its other logs, where
 * Logs Insights queries it by its fields.
 * <p>
 * Each line has <code>usage</code>, being <code>page</code>,
 * <code>action</code>, <code>timing</code> or <code>error</code>, the
 * <code>visit</code>, a random id the front end makes for each visit, and the
 * <code>path</code> of the page. An action has its <code>target</code>, a
 * timing its <code>name</code> and <code>ms</code>, and an error its
 * <code>message</code>.
 * <p>
 * It names no one. Only these fields are written, each limited in length, a
 * path never keeps its query string, and the address the request came from is
 * never written.
 * <p>
 * The OfficeCloud Vite plugin adds the script sending them to the front end.
 * Link {@link #PATH} to {@link #record} with <code>POST</code>. The path avoids
 * words that ad blockers stop.
 *
 * @author Daniel Sagenschneider
 */
public class UsageEndpoint {

	/**
	 * Path the front end sends to, by default.
	 */
	public static final String PATH = "/api/alive";

	/**
	 * Largest request taken.
	 */
	public static final int MOST_BYTES = 32 * 1024;

	/**
	 * Most events taken from one request, as the front end sends at most this.
	 */
	public static final int MOST_EVENTS = 50;

	/**
	 * A visit's id, as the front end makes it.
	 */
	private static final Pattern VISIT = Pattern.compile("[A-Za-z0-9-]{8,64}");

	/**
	 * A timing's name.
	 */
	private static final Pattern TIMING_NAME = Pattern.compile("[a-z][a-z0-9-]{0,39}");

	/**
	 * Longest a timing is recorded as, being an hour.
	 */
	private static final long LONGEST_MS = 60L * 60L * 1000L;

	/**
	 * {@link ObjectMapper}.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Writes each line to standard output, which Lambda sends to the function's
	 * log group.
	 */
	private static final Consumer<String> STANDARD_OUTPUT = (line) -> {
		PrintStream out = System.out;
		out.println(line);
		out.flush();
	};

	/**
	 * Where each line is written, standard output unless testing.
	 */
	private static volatile Consumer<String> lines = STANDARD_OUTPUT;

	/**
	 * Specifies where each line is written, for testing.
	 *
	 * @param writer Writer of each line, or <code>null</code> for standard
	 *               output.
	 */
	static void writeLinesTo(Consumer<String> writer) {
		lines = (writer != null) ? writer : STANDARD_OUTPUT;
	}

	/**
	 * Records the events the front end sends.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to read the request.
	 */
	public void record(ServerHttpConnection connection) throws IOException {
		HttpRequest request = connection.getRequest();
		HttpResponse response = connection.getResponse();

		// Only from the application's own pages
		HttpHeader site = request.getHeaders().getHeader("sec-fetch-site");
		if ((site != null) && !"same-origin".equals(site.getValue())) {
			response.setStatus(HttpStatus.FORBIDDEN);
			return;
		}

		// Small requests only
		byte[] body = request.getEntity().readNBytes(MOST_BYTES + 1);
		if (body.length > MOST_BYTES) {
			response.setStatus(HttpStatus.REQUEST_ENTITY_TOO_LARGE);
			return;
		}
		JsonNode sent;
		try {
			sent = mapper.readTree(new String(body, StandardCharsets.UTF_8));
		} catch (JacksonException ex) {
			response.setStatus(HttpStatus.BAD_REQUEST);
			return;
		}
		String visit = sent.path("visit").asString("");
		JsonNode events = sent.path("events");
		if (!VISIT.matcher(visit).matches() || !events.isArray()) {
			response.setStatus(HttpStatus.BAD_REQUEST);
			return;
		}

		// Each event a line, with only the fields known
		int count = 0;
		for (JsonNode event : events) {
			if (count++ >= MOST_EVENTS) {
				break;
			}
			ObjectNode line = line(visit, event);
			if (line != null) {
				lines.accept(line.toString());
			}
		}
		response.setStatus(HttpStatus.NO_CONTENT);
	}

	/**
	 * Makes the line for an event.
	 *
	 * @param visit Id of the visit.
	 * @param event Event as sent.
	 * @return Line, or <code>null</code> if not an event recorded.
	 */
	static ObjectNode line(String visit, JsonNode event) {
		String type = event.path("type").asString("");
		ObjectNode line = mapper.createObjectNode();
		line.put("usage", type);
		line.put("visit", visit);
		line.put("path", path(event.path("path").asString("")));
		switch (type) {
		case "page":
			break;
		case "action":
			line.put("target", limit(event.path("target").asString(""), 80));
			break;
		case "timing":
			String name = event.path("name").asString("");
			long ms = event.path("ms").asLong(-1);
			if (!TIMING_NAME.matcher(name).matches() || (ms < 0) || (ms > LONGEST_MS)) {
				return null;
			}
			line.put("name", name);
			line.put("ms", ms);
			break;
		case "error":
			line.put("message", limit(event.path("message").asString(""), 300));
			break;
		default:
			return null;
		}
		return line;
	}

	/**
	 * Obtains the path, without any query string or fragment.
	 *
	 * @param path Path as sent.
	 * @return Path to record.
	 */
	private static String path(String path) {
		int end = path.length();
		for (char separator : new char[] { '?', '#' }) {
			int index = path.indexOf(separator);
			if ((index >= 0) && (index < end)) {
				end = index;
			}
		}
		String plain = path.substring(0, end);
		return plain.startsWith("/") ? limit(plain, 200) : "/";
	}

	/**
	 * Limits text to a length, removing control characters.
	 *
	 * @param text   Text.
	 * @param length Longest length.
	 * @return Text limited.
	 */
	private static String limit(String text, int length) {
		String plain = text.replaceAll("\\p{Cntrl}", " ");
		return (plain.length() > length) ? plain.substring(0, length) : plain;
	}

}
