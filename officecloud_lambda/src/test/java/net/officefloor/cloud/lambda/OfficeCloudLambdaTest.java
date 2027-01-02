package net.officefloor.cloud.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import net.officefloor.compile.OfficeFloorCompiler;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.plugin.section.clazz.ClassSectionSource;
import net.officefloor.server.http.HttpHeader;
import net.officefloor.server.http.HttpRequest;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.server.http.test.ExternalServerRunner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tests {@link OfficeCloudLambda} with function URL events, in the JVM.
 *
 * @author Daniel Sagenschneider
 */
public class OfficeCloudLambdaTest {

	private static final ObjectMapper mapper = new ObjectMapper();

	private final java.util.function.Supplier<String> doorKey = OfficeCloudLambda.doorKey;

	@AfterEach
	public void close() throws Exception {
		OfficeCloudLambda.doorKey = this.doorKey;
		OfficeCloudLambda.close();
	}

	/*
	 * ============================ Requests ============================
	 */

	public static class Echo {
		public void service(ServerHttpConnection connection) throws IOException {
			HttpRequest request = connection.getRequest();
			net.officefloor.server.http.HttpResponse response = connection.getResponse();
			StringBuilder text = new StringBuilder();
			text.append(request.getMethod().getName()).append(' ').append(request.getUri()).append(" secure=")
					.append(connection.isSecure()).append('\n');
			for (HttpHeader header : request.getHeaders()) {
				text.append(header.getName()).append('=').append(header.getValue()).append('\n');
			}
			text.append("body=").append(new String(request.getEntity().readAllBytes(), StandardCharsets.UTF_8));
			response.setContentType("text/plain", null);
			response.getEntityWriter().write(text.toString());
		}
	}

	@Test
	public void get() throws Exception {
		JsonNode response = this.handle(Echo.class, event("GET", "/api/items", "page=2&size=10"));
		assertEquals(200, response.path("statusCode").asInt());
		String body = body(response);
		assertTrue(body.startsWith("GET /api/items?page=2&size=10 secure=true\n"), body);
		assertTrue(body.contains("host=abc.lambda-url.us-east-1.on.aws\n"), body);
		assertEquals("text/plain", response.path("headers").path("Content-Type").asString());
	}

	@Test
	public void postText() throws Exception {
		ObjectNode event = event("POST", "/api/items", "");
		event.put("body", "{\"name\":\"first\"}");
		event.put("isBase64Encoded", false);
		String body = body(this.handle(Echo.class, event));
		assertTrue(body.startsWith("POST /api/items secure=true\n"), body);
		assertTrue(body.endsWith("body={\"name\":\"first\"}"), body);
	}

	@Test
	public void postBase64() throws Exception {
		ObjectNode event = event("PUT", "/api/items/1", "");
		event.put("body", Base64.getEncoder().encodeToString("binary".getBytes(StandardCharsets.UTF_8)));
		event.put("isBase64Encoded", true);
		assertTrue(body(this.handle(Echo.class, event)).endsWith("body=binary"));
	}

	@Test
	public void cookiesJoinedIntoHeader() throws Exception {
		ObjectNode event = event("GET", "/me", "");
		event.putArray("cookies").add("__Host-officecloud_session=abc.def").add("other=1");
		String body = body(this.handle(Echo.class, event));
		assertTrue(body.contains("cookie=__Host-officecloud_session=abc.def; other=1\n"), body);
	}

	/*
	 * ============================ Responses ============================
	 */

	public static class Respond {
		public void service(ServerHttpConnection connection) throws IOException {
			net.officefloor.server.http.HttpResponse response = connection.getResponse();
			response.setStatus(net.officefloor.server.http.HttpStatus.CREATED);
			response.getHeaders().addHeader("x-one", "1");
			response.getHeaders().addHeader("x-repeat", "a");
			response.getHeaders().addHeader("x-repeat", "b");
			response.getCookies().setCookie("first", "1", (cookie) -> cookie.setSecure(true).setHttpOnly(true));
			response.getCookies().setCookie("second", "2");
			OutputStream entity = response.getEntity();
			for (int i = 0; i < 256; i++) {
				entity.write(i);
			}
		}
	}

	@Test
	public void response() throws Exception {
		JsonNode response = this.handle(Respond.class, event("POST", "/api/items", ""));
		assertEquals(201, response.path("statusCode").asInt());
		assertEquals("1", response.path("headers").path("x-one").asString());
		assertEquals("a, b", response.path("headers").path("x-repeat").asString(), "Repeated headers joined");

		// Each cookie kept separately
		List<String> cookies = new ArrayList<>();
		response.path("cookies").forEach((cookie) -> cookies.add(cookie.asString()));
		assertEquals(2, cookies.size(), cookies.toString());
		assertTrue(cookies.get(0).startsWith("first=1"), cookies.get(0));
		assertTrue(cookies.get(0).contains("Secure") && cookies.get(0).contains("HttpOnly"), cookies.get(0));
		assertTrue(cookies.get(1).startsWith("second=2"), cookies.get(1));
		assertFalse(response.path("headers").has("set-cookie"));

		// Binary body
		assertTrue(response.path("isBase64Encoded").asBoolean());
		byte[] bytes = Base64.getDecoder().decode(response.path("body").asString());
		assertEquals(256, bytes.length);
		for (int i = 0; i < 256; i++) {
			assertEquals((byte) i, bytes[i]);
		}
	}

	public static class Empty {
		public void service(ServerHttpConnection connection) {
			// No content
		}
	}

	@Test
	public void noContent() throws Exception {
		JsonNode response = this.handle(Empty.class, event("DELETE", "/api/items/1", ""));
		assertEquals(204, response.path("statusCode").asInt());
		assertFalse(response.has("body"));
		assertFalse(response.has("cookies"));
	}

	public static class Fail {
		public void service(ServerHttpConnection connection) throws Exception {
			throw new Exception("Internal detail");
		}
	}

	@Test
	public void failureWithoutStackTrace() throws Exception {
		JsonNode response = this.handle(Fail.class, event("GET", "/fail", ""));
		assertEquals(500, response.path("statusCode").asInt());
		String body = response.has("body") ? body(response) : "";
		assertFalse(body.contains("Internal detail"), body);
		assertFalse(body.contains("at net.officefloor"), body);
	}

	public static class Large {
		public void service(ServerHttpConnection connection) throws IOException {
			connection.getResponse().getEntity().write(new byte[OfficeCloudLambda.MAX_BODY_BYTES + 1]);
		}
	}

	@Test
	public void tooLargeForLambda() throws Exception {
		JsonNode response = this.handle(Large.class, event("GET", "/large", ""));
		assertEquals(500, response.path("statusCode").asInt());
		assertFalse(response.has("body"));
	}

	@Test
	public void notFunctionUrlEvent() throws Exception {
		this.open(Echo.class);
		assertEquals(400, invoke("{\"source\":\"aws.events\"}").path("statusCode").asInt());
		assertEquals(400, invoke("not json").path("statusCode").asInt());
	}

	@Test
	public void keptOpenBetweenRequests() throws Exception {
		this.open(Echo.class);
		for (int i = 0; i < 3; i++) {
			assertEquals(200, invoke(event("GET", "/again", "").toString()).path("statusCode").asInt());
		}
	}

	@Test
	public void scheduledToKeepSnapshot() throws Exception {
		this.open(Echo.class);
		assertEquals(204, invoke("{\"source\":\"aws.events\",\"detail-type\":\"Scheduled Event\",\"detail\":{}}")
				.path("statusCode").asInt());
	}

	@Test
	public void openedBeforeSnapshot() throws Exception {
		// SnapStart calls the hook before taking the snapshot
		ExternalServerRunner.startExternalServer("SERVICE", "service", null, (architect, context) -> {
			architect.enableAutoWireObjects();
			architect.addOfficeSection("SERVICE", ClassSectionSource.class.getName(), Echo.class.getName());
		}, () -> OfficeCloudLambda.SNAPSHOT.beforeCheckpoint(null));

		// Resumed, it serves at once, as already open
		assertEquals(200, invoke(event("GET", "/resumed", "").toString()).path("statusCode").asInt());
	}

	@Test
	public void plainServerWhenNotOnLambda() throws Exception {
		int port = freePort();
		OfficeFloor[] officeFloor = new OfficeFloor[1];
		ExternalServerRunner.startExternalServer("SERVICE", "service", null, (architect, context) -> {
			architect.enableAutoWireObjects();
			architect.addOfficeSection("SERVICE", ClassSectionSource.class.getName(), Echo.class.getName());
		}, () -> {
			OfficeFloorCompiler compiler = OfficeFloorCompiler.newOfficeFloorCompiler(null);
			compiler.addProperty("http.port", String.valueOf(port));
			compiler.addProperty("https.port", String.valueOf(freePort()));
			officeFloor[0] = compiler.compile("OfficeFloor");
			officeFloor[0].openOfficeFloor();
		});
		try {
			HttpResponse<String> response = HttpClient.newHttpClient().send(
					java.net.http.HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/plain")).build(),
					BodyHandlers.ofString());
			assertEquals(200, response.statusCode());
			assertTrue(response.body().startsWith("GET /plain secure=false"), response.body());
		} finally {
			officeFloor[0].close();
		}
	}

	/*
	 * ============================ Webhooks ============================
	 */

	/**
	 * Status of a request with the door header, or without if <code>null</code>.
	 */
	private int door(String path, String header, String value) throws Exception {
		ObjectNode event = event("POST", path, "");
		if (value != null) {
			((ObjectNode) event.path("headers")).put(header, value);
		}
		return invoke(event.toString()).path("statusCode").asInt();
	}

	@Test
	public void onlyThroughTheRightDoor() throws Exception {
		OfficeCloudLambda.doorKey = () -> "the-key";
		this.open(Echo.class);
		String header = "x-officecloud-door";

		// Webhooks' own function URL, only for webhooks
		assertEquals(200, this.door("/api/webhooks/stripe", header, "webhook:the-key"));
		assertEquals(200, this.door("/api/webhooks/stripe", "X-OfficeCloud-Door", "webhook:the-key"));
		for (String path : new String[] { "/api/orders", "/", "/api/webhooks", "/api/webhooks/",
				"/api/webhooks/../orders", "/api/webhooks/%2e%2e/orders", "/api/webhooks//orders",
				"/api/webhooks/..%2forders", "/api/webhooks/a;/../b" }) {
			assertEquals(403, this.door(path, header, "webhook:the-key"), path);
		}

		// Signed function URL, for the rest
		assertEquals(200, this.door("/api/orders", header, "signed:the-key"));

		// Not through CloudFront
		for (String value : new String[] { null, "", "the-key", "webhook:", "signed:", "webhook:guess", "signed:guess",
				"signed:the-key2", "webhook:null" }) {
			assertEquals(403, this.door("/api/webhooks/stripe", header, value), value);
			assertEquals(403, this.door("/api/orders", header, value), value);
		}
	}

	@Test
	public void neverOpenForWantOfKey() throws Exception {
		OfficeCloudLambda.doorKey = () -> "";
		this.open(Echo.class);
		assertEquals(403, this.door("/api/orders", "x-officecloud-door", "signed:"));
		assertEquals(403, this.door("/api/webhooks/stripe", "x-officecloud-door", "webhook:"));
	}

	@Test
	public void doorKeyNeverGivenToApplication() throws Exception {
		OfficeCloudLambda.doorKey = () -> "the-key";
		ObjectNode event = event("POST", "/api/webhooks/stripe", "");
		((ObjectNode) event.path("headers")).put("x-officecloud-door", "webhook:the-key").put("stripe-signature", "t=1");
		event.put("body", Base64.getEncoder().encodeToString("{ \"a\":1}\n".getBytes(StandardCharsets.UTF_8)));
		event.put("isBase64Encoded", true);
		String body = body(this.handle(Echo.class, event));
		assertFalse(body.contains("the-key"), body);
		assertTrue(body.contains("stripe-signature=t=1\n"), body);
		assertTrue(body.endsWith("body={ \"a\":1}\n"), body);
	}

	@Test
	public void weeklyCallWithWebhooks() throws Exception {
		OfficeCloudLambda.doorKey = () -> "the-key";
		this.open(Echo.class);
		assertEquals(204, invoke("{\"source\":\"aws.events\",\"detail-type\":\"Scheduled Event\",\"detail\":{}}")
				.path("statusCode").asInt());
	}

	/*
	 * ============================ Schedules ============================
	 */

	public static class Work {

		static final List<String> done = new ArrayList<>();

		static int status = 204;

		public void service(ServerHttpConnection connection) throws IOException {
			HttpRequest request = connection.getRequest();
			done.add(request.getMethod().getName() + " " + request.getUri() + " "
					+ request.getEntity().readAllBytes().length);
			connection.getResponse().setStatus(net.officefloor.server.http.HttpStatus.getHttpStatus(status));
		}
	}

	private static String due(String path) {
		return "{\"officecloudSchedule\":\"" + path + "\"}";
	}

	@Test
	public void workOnSchedule() throws Exception {
		Work.done.clear();
		Work.status = 200;
		OfficeCloudLambda.doorKey = () -> "the-key"; // is not through CloudFront, so has none
		this.open(Work.class);
		assertEquals(204, invoke(due("/api/schedule/payments/check")).path("statusCode").asInt());
		assertEquals(List.of("POST /api/schedule/payments/check 0"), Work.done);
	}

	/**
	 * The function itself fails, as only then does AWS call again.
	 */
	@Test
	public void workOnScheduleFails() throws Exception {
		Work.done.clear();
		this.open(Work.class);
		for (int status : new int[] { 302, 404, 500 }) {
			Work.status = status;
			IOException failure = assertThrows(IOException.class, () -> invoke(due("/api/schedule/check")));
			assertTrue(failure.getMessage().contains("answered " + status), failure.getMessage());
		}
		assertEquals(3, Work.done.size());
		assertThrows(IOException.class, () -> invoke(due("/api/orders")), "Only the path of a schedule");
		assertEquals(3, Work.done.size());
	}

	@Test
	public void workOnScheduleRefusedToRequests() throws Exception {
		Work.done.clear();
		Work.status = 200;
		this.open(Work.class);
		for (String path : new String[] { "/api/schedule/check", "/api/schedule/", "/api/schedule",
				"//api/schedule/check", "/api//schedule/check", "/api/./schedule/check", "/api/x/../schedule/check",
				"/../api/schedule/check", "/api/%73chedule/check", "/api/%2573chedule/check", "/api%2fschedule/check",
				"/api/schedule%2Fcheck", "/API/Schedule/check", "/api;a=b/schedule/check", "/api\\schedule\\check",
				"/api/webhooks/../schedule/check", "/api/%2525252525252573chedule/check" }) {
			assertEquals(403, invoke(event("POST", path, "").toString()).path("statusCode").asInt(), path);
		}
		assertEquals(List.of(), Work.done);

		// The event's field can not be given by a request
		ObjectNode event = event("POST", "/api/orders", "officecloudSchedule=/api/schedule/check");
		event.put("body", due("/api/schedule/check"));
		event.put("isBase64Encoded", false);
		((ObjectNode) event.path("headers")).put("officecloudschedule", "/api/schedule/check");
		assertEquals(204, invoke(event.toString()).path("statusCode").asInt());
		event.put("officecloudSchedule", "/api/schedule/check");
		assertEquals(204, invoke(event.toString()).path("statusCode").asInt());
		assertEquals(2, Work.done.size());
		assertTrue(Work.done.stream().allMatch((done) -> done.startsWith("POST /api/orders?")), Work.done.toString());

		// Others are as they were
		for (String path : new String[] { "/api/schedules", "/api/scheduled/one", "/api/orders/100%", "/schedule",
				"/api/a+b", "/" }) {
			assertEquals(204, invoke(event("GET", path, "").toString()).path("statusCode").asInt(), path);
		}
	}

	/*
	 * ============================ Helpers ============================
	 */

	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	/**
	 * Creates a function URL event, payload version 2.0.
	 */
	private static ObjectNode event(String method, String path, String query) {
		ObjectNode event = mapper.createObjectNode();
		event.put("version", "2.0");
		event.put("routeKey", "$default");
		event.put("rawPath", path);
		event.put("rawQueryString", query);
		ObjectNode headers = event.putObject("headers");
		headers.put("host", "abc.lambda-url.us-east-1.on.aws");
		headers.put("x-forwarded-proto", "https");
		ObjectNode http = event.putObject("requestContext").putObject("http");
		http.put("method", method);
		http.put("path", path);
		http.put("protocol", "HTTP/1.1");
		http.put("sourceIp", "203.0.113.1");
		event.put("isBase64Encoded", false);
		return event;
	}

	private static String body(JsonNode response) {
		String body = response.path("body").asString();
		return response.path("isBase64Encoded").asBoolean()
				? new String(Base64.getDecoder().decode(body), StandardCharsets.UTF_8)
				: body;
	}

	private void open(Class<?> sectionClass) throws Exception {
		ExternalServerRunner.startExternalServer("SERVICE", "service", null, (architect, context) -> {
			architect.enableAutoWireObjects();
			architect.addOfficeSection("SERVICE", ClassSectionSource.class.getName(), sectionClass.getName());
		}, () -> OfficeCloudLambda.open());
	}

	private JsonNode handle(Class<?> sectionClass, ObjectNode event) throws Exception {
		this.open(sectionClass);
		return invoke(event.toString());
	}

	private static JsonNode invoke(String event) throws Exception {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		new OfficeCloudLambda().handleRequest(new ByteArrayInputStream(event.getBytes(StandardCharsets.UTF_8)),
				output);
		return mapper.readTree(output.toByteArray());
	}

}
