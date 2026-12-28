package net.officefloor.cloud.ses.test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.LocalMessage;
import net.officefloor.cloud.cloudformation.LocalStandInType;
import net.officefloor.cloud.ses.SesConnect;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Stands in for Amazon SES while the application runs locally. It answers
 * SES's own call to send an email, on the application's own origin, and keeps
 * the email in memory as a {@link LocalMessage}. So the application sends as it
 * does on AWS, to anyone, and nobody receives it.
 * <p>
 * AWS Emulator's SES would refuse most of these, as it sends only to verified
 * addresses, as a new AWS account does.
 * <p>
 * Never used once deployed to AWS.
 *
 * @author Daniel Sagenschneider
 */
public class SesLocalMailbox implements LocalStandInType {

	/**
	 * Type of the stand in.
	 */
	public static final String TYPE = "ses-mailbox";

	/**
	 * Path served, on the application's origin.
	 */
	public static final String PATH = "/.local/ses/";

	/**
	 * SES's own path to send an email, below the address of the stand in.
	 */
	private static final String SEND = "v2/email/outbound-emails";

	/**
	 * Most emails kept, the oldest going first.
	 */
	static final int MAX_EMAILS = 200;

	/**
	 * Largest email accepted, as SES's own limit for an email sent this way.
	 */
	private static final int MAX_BYTES = 10 * 1024 * 1024;

	private static final ObjectMapper mapper = new ObjectMapper();

	/*
	 * =================== LocalStandInType =======================
	 */

	@Override
	public String getType() {
		return TYPE;
	}

	@Override
	public Started start(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception {
		String address = context.getSetting(FrontDoor.ORIGIN_SETTING) + PATH.substring(0, PATH.length() - 1);
		Deque<LocalMessage> emails = new ArrayDeque<>();
		return new Started() {

			@Override
			public Map<String, HttpHandler> getRoutes() {
				return Map.of(PATH, (exchange) -> receive(exchange, emails));
			}

			@Override
			public Map<String, String> getEnvironment() {
				return Map.of(SesConnect.LOCAL_VARIABLE, address);
			}

			@Override
			public Optional<Supplier<List<LocalMessage>>> getMessages() {
				return Optional.of(() -> {
					synchronized (emails) {
						return new ArrayList<>(emails);
					}
				});
			}
		};
	}

	/**
	 * Receives an email the application sends.
	 */
	private static void receive(HttpExchange exchange, Deque<LocalMessage> emails) throws IOException {
		if (!("POST " + PATH + SEND).equals(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath())) {
			send(exchange, 404, Map.of("message", "Not found"));
			return;
		}
		byte[] body;
		try (InputStream input = exchange.getRequestBody()) {
			body = input.readNBytes(MAX_BYTES + 1);
		}
		if (body.length > MAX_BYTES) {
			send(exchange, 413, Map.of("message", "The email is too large"));
			return;
		}
		String id = UUID.randomUUID().toString();
		LocalMessage email = read(id, mapper.readTree(new String(body, StandardCharsets.UTF_8)));
		synchronized (emails) {
			emails.addLast(email);
			if (emails.size() > MAX_EMAILS) {
				emails.removeFirst();
			}
		}
		send(exchange, 200, Map.of("MessageId", id));
	}

	private static LocalMessage read(String id, JsonNode request) {
		List<String> to = new ArrayList<>();
		for (String kind : new String[] { "ToAddresses", "CcAddresses", "BccAddresses" }) {
			request.path("Destination").path(kind).forEach((address) -> to.add(address.asString()));
		}
		JsonNode simple = request.path("Content").path("Simple");
		return new LocalMessage("ses-" + id, LocalMessage.EMAIL, String.join(", ", to),
				request.path("FromEmailAddress").asString(null), simple.path("Subject").path("Data").asString(null),
				System.currentTimeMillis(), simple.path("Body").path("Text").path("Data").asString(null),
				simple.path("Body").path("Html").path("Data").asString(null));
	}

	private static void send(HttpExchange exchange, int status, Map<String, String> answer) throws IOException {
		byte[] bytes = mapper.writeValueAsBytes(answer);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length);
		try (OutputStream output = exchange.getResponseBody()) {
			output.write(bytes);
		}
	}

}
