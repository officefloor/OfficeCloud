package net.officefloor.cloud.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.officefloor.plugin.section.clazz.ClassSectionSource;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.server.http.test.ExternalServerRunner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tests {@link UsageEndpoint}, through function URL events in the JVM.
 *
 * @author Daniel Sagenschneider
 */
public class UsageEndpointTest {

	private static final ObjectMapper mapper = new ObjectMapper();

	private static final String VISIT = "5f0c6a52-8a1e-4d55-9e0e-2c4b1f7e9a10";

	private final List<String> lines = new CopyOnWriteArrayList<>();

	public static class Service extends UsageEndpoint {
		public void service(ServerHttpConnection connection) throws IOException {
			this.record(connection);
		}
	}

	@BeforeEach
	public void open() throws Exception {
		UsageEndpoint.writeLinesTo(this.lines::add);
		ExternalServerRunner.startExternalServer("SERVICE", "service", null, (architect, context) -> {
			architect.enableAutoWireObjects();
			architect.addOfficeSection("SERVICE", ClassSectionSource.class.getName(), Service.class.getName());
		}, () -> OfficeCloudLambda.open());
	}

	@AfterEach
	public void close() throws Exception {
		UsageEndpoint.writeLinesTo(null);
		OfficeCloudLambda.close();
	}

	@Test
	public void eachEventALine() throws Exception {
		int status = this.send("""
				{ "visit": "%s", "events": [
				  { "type": "page", "path": "/products" },
				  { "type": "action", "path": "/products", "target": "add to cart" },
				  { "type": "timing", "path": "/products", "name": "load", "ms": 812 },
				  { "type": "error", "path": "/products", "message": "Cannot read properties of undefined" }
				] }""".formatted(VISIT), "same-origin");
		assertEquals(204, status);
		assertEquals(List.of( //
				"{\"usage\":\"page\",\"visit\":\"" + VISIT + "\",\"path\":\"/products\"}",
				"{\"usage\":\"action\",\"visit\":\"" + VISIT + "\",\"path\":\"/products\",\"target\":\"add to cart\"}",
				"{\"usage\":\"timing\",\"visit\":\"" + VISIT + "\",\"path\":\"/products\",\"name\":\"load\",\"ms\":812}",
				"{\"usage\":\"error\",\"visit\":\"" + VISIT
						+ "\",\"path\":\"/products\",\"message\":\"Cannot read properties of undefined\"}"),
				this.lines);
	}

	@Test
	public void namesNoOne() throws Exception {
		assertEquals(204, this.send("""
				{ "visit": "%s", "email": "someone@example.com", "events": [
				  { "type": "page", "path": "/orders?email=someone@example.com#top", "name": "Someone" },
				  { "type": "action", "path": "orders", "target": "line\\none" }
				] }""".formatted(VISIT), "same-origin"));
		String written = String.join("\n", this.lines);
		assertFalse(written.contains("someone@example.com"), written);
		assertFalse(written.contains("Someone"), "Only the fields known: " + written);
		assertFalse(written.contains("203.0.113.1"), "Never the address the request came from");
		assertTrue(this.lines.get(0).contains("\"path\":\"/orders\""), this.lines.get(0));
		assertTrue(this.lines.get(1).contains("\"path\":\"/\""), "A path is a path: " + this.lines.get(1));
		assertTrue(this.lines.get(1).contains("\"target\":\"line one\""), "One line each: " + this.lines.get(1));
	}

	@Test
	public void limited() throws Exception {
		StringBuilder events = new StringBuilder();
		for (int i = 0; i < UsageEndpoint.MOST_EVENTS + 10; i++) {
			events.append(i == 0 ? "" : ",").append("{ \"type\": \"action\", \"path\": \"/\", \"target\": \"")
					.append("a".repeat(200)).append("\" }");
		}
		assertEquals(204, this.send("{ \"visit\": \"" + VISIT + "\", \"events\": [" + events + "] }", null));
		assertEquals(UsageEndpoint.MOST_EVENTS, this.lines.size(), "No more events than the front end sends");
		assertEquals(80, mapper.readTree(this.lines.get(0)).path("target").asString().length());
	}

	@Test
	public void onlyEventsKnown() throws Exception {
		assertEquals(204, this.send("""
				{ "visit": "%s", "events": [
				  { "type": "unknown", "path": "/" },
				  { "type": "timing", "path": "/", "name": "load", "ms": -5 },
				  { "type": "timing", "path": "/", "name": "Not A Name", "ms": 5 },
				  { "type": "timing", "path": "/", "name": "load", "ms": 999999999 }
				] }""".formatted(VISIT), "same-origin"));
		assertEquals(List.of(), this.lines);
	}

	@Test
	public void refused() throws Exception {
		assertEquals(403, this.send("{ \"visit\": \"" + VISIT + "\", \"events\": [] }", "cross-site"),
				"Only from the application's own pages");
		assertEquals(400, this.send("not json", null));
		assertEquals(400, this.send("{ \"visit\": \"short\", \"events\": [] }", null), "Visit id as made");
		assertEquals(400, this.send("{ \"visit\": \"" + VISIT + "\" }", null));
		assertEquals(413, this.send("{ \"visit\": \"" + VISIT + "\", \"events\": [], \"x\": \""
				+ "x".repeat(UsageEndpoint.MOST_BYTES) + "\" }", null));
		assertEquals(List.of(), this.lines);
	}

	private int send(String body, String site) throws Exception {
		ObjectNode event = mapper.createObjectNode();
		event.put("version", "2.0");
		event.put("routeKey", "$default");
		event.put("rawPath", UsageEndpoint.PATH);
		event.put("rawQueryString", "");
		ObjectNode headers = event.putObject("headers");
		headers.put("host", "abc.lambda-url.us-east-1.on.aws");
		headers.put("x-forwarded-proto", "https");
		headers.put("content-type", "application/json");
		if (site != null) {
			headers.put("sec-fetch-site", site);
		}
		ObjectNode http = event.putObject("requestContext").putObject("http");
		http.put("method", "POST");
		http.put("path", UsageEndpoint.PATH);
		http.put("protocol", "HTTP/1.1");
		http.put("sourceIp", "203.0.113.1");
		event.put("body", body);
		event.put("isBase64Encoded", false);

		ByteArrayOutputStream output = new ByteArrayOutputStream();
		new OfficeCloudLambda().handleRequest(
				new ByteArrayInputStream(event.toString().getBytes(StandardCharsets.UTF_8)), output);
		JsonNode response = mapper.readTree(output.toByteArray());
		return response.path("statusCode").asInt();
	}

}
