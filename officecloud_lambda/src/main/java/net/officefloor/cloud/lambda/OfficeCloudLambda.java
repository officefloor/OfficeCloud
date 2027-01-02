package net.officefloor.cloud.lambda;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.Schedules;
import net.officefloor.compile.OfficeFloorCompiler;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.server.http.HttpHeader;
import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.HttpVersion;
import net.officefloor.server.http.impl.NonMaterialisedHttpHeader;
import net.officefloor.server.http.impl.NonMaterialisedHttpHeaders;
import net.officefloor.server.http.impl.ProcessAwareServerHttpConnectionManagedObject;
import net.officefloor.server.http.impl.SerialisableHttpHeader;
import net.officefloor.server.stream.StreamBufferPool;
import net.officefloor.server.stream.impl.ByteSequence;
import net.officefloor.server.stream.impl.ThreadLocalStreamBufferPool;
import tools.jackson.databind.JsonNode;
import org.crac.Context;
import org.crac.Core;
import org.crac.Resource;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * AWS Lambda handler running an OfficeFloor application behind a function URL.
 * <p>
 * The handler is <code>net.officefloor.cloud.lambda.OfficeCloudLambda::handleRequest</code>.
 * It takes the function URL event, payload version 2.0, hands the request to
 * OfficeFloor's HTTP handling, and returns the response. OfficeFloor is opened
 * once, on the first request, and kept for the following ones.
 * <p>
 * Nothing about a request is logged, as headers, cookies and bodies may hold
 * secrets. Stack traces are never sent in a response.
 * <p>
 * With Lambda's SnapStart, OfficeFloor is opened before the snapshot is taken
 * instead, so a copy resumed from it serves its first request at once.
 *
 * @author Daniel Sagenschneider
 */
public class OfficeCloudLambda {

	/**
	 * Most bytes of a response body. Lambda allows 6 MB for the whole response,
	 * and the body is sent as base64, which is a third larger.
	 */
	public static final int MAX_BODY_BYTES = 4 * 1024 * 1024;

	/**
	 * Longest time to wait for a response. Lambda's own timeout ends the request
	 * before this.
	 */
	private static final long MAX_WAIT_SECONDS = 15 * 60;

	/**
	 * {@link Logger}.
	 */
	private static final Logger LOGGER = Logger.getLogger(OfficeCloudLambda.class.getName());

	/**
	 * Source of the event when called on a schedule, to keep the snapshot.
	 */
	static final String SCHEDULED_SOURCE = "aws.events";

	/**
	 * Detail type of the event when called on a schedule.
	 */
	static final String SCHEDULED_DETAIL_TYPE = "Scheduled Event";

	/**
	 * Opens OfficeFloor before Lambda's SnapStart takes the function's snapshot,
	 * so each copy resumes with it open, and its first request is quick. Without
	 * SnapStart, such as on AWS Emulator, it is never called, and OfficeFloor
	 * opens on the first request. Held here, as CRaC keeps only a weak reference.
	 */
	static final Resource SNAPSHOT = new Resource() {

		@Override
		public void beforeCheckpoint(Context<? extends Resource> context) {
			try {
				open();
			} catch (Exception ex) {
				LOGGER.log(Level.WARNING, "Failed to open before the snapshot, so opening on the first request", ex);
			}
		}

		@Override
		public void afterRestore(Context<? extends Resource> context) {
			// Connections are made as requests need them
		}
	};

	static {
		Core.getGlobalContext().register(SNAPSHOT);
	}

	/**
	 * Obtains the secret CloudFront sends with each request, or <code>null</code>
	 * if the application has no webhooks, so its only function URL takes requests
	 * from CloudFront alone. Replaced by tests.
	 */
	static java.util.function.Supplier<String> doorKey = () -> System
			.getenv(AwsDeployment.environmentVariable(FrontDoor.DOOR_KEY_SETTING));

	/**
	 * {@link ObjectMapper}.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * {@link StreamBufferPool}.
	 */
	private static final StreamBufferPool<ByteBuffer> bufferPool = new ThreadLocalStreamBufferPool(
			() -> ByteBuffer.allocateDirect(8 * 1024), 10, 1000);

	/**
	 * Running instance.
	 */
	private static Instance instance;

	/**
	 * Running OfficeFloor and its HTTP server.
	 */
	private static class Instance {

		private final OfficeFloor officeFloor;

		private final LambdaHttpServerImplementation.Capture server;

		private Instance(OfficeFloor officeFloor, LambdaHttpServerImplementation.Capture server) {
			this.officeFloor = officeFloor;
			this.server = server;
		}
	}

	/**
	 * Opens OfficeFloor, if not already open.
	 *
	 * @throws Exception If fails to open.
	 */
	public static synchronized void open() throws Exception {
		getInstance();
	}

	/**
	 * Closes OfficeFloor, if open.
	 *
	 * @throws Exception If fails to close.
	 */
	public static synchronized void close() throws Exception {
		if (instance == null) {
			return;
		}
		try {
			instance.officeFloor.close();
		} finally {
			instance = null;
		}
	}

	/**
	 * Obtains the running {@link Instance}, opening OfficeFloor if needed.
	 *
	 * @return {@link Instance}.
	 * @throws Exception If fails to open.
	 */
	private static synchronized Instance getInstance() throws Exception {
		if (instance != null) {
			return instance;
		}
		OfficeFloor[] officeFloor = new OfficeFloor[1];
		LambdaHttpServerImplementation.Capture server = LambdaHttpServerImplementation.capture(() -> {
			OfficeFloorCompiler compiler = OfficeFloorCompiler.newOfficeFloorCompiler(null);
			officeFloor[0] = compiler.compile("OfficeFloor");
			if (officeFloor[0] == null) {
				throw new IllegalStateException("Failed to compile OfficeFloor");
			}
			officeFloor[0].openOfficeFloor();
		});
		instance = new Instance(officeFloor[0], server);
		return instance;
	}

	/**
	 * Handles the function URL event.
	 *
	 * @param input  Event JSON.
	 * @param output Response JSON.
	 * @throws IOException If fails to read or write, or work on a schedule fails.
	 */
	public void handleRequest(InputStream input, OutputStream output) throws IOException {
		ObjectNode response;
		try {
			response = this.service(input);
		} catch (ScheduleFailedException ex) {
			throw ex; // so AWS calls again
		} catch (Exception ex) {
			LOGGER.log(Level.SEVERE, "Failed to service request", ex);
			response = errorResponse(500);
		}
		mapper.writeValue(output, response);
	}

	/**
	 * Work on a schedule failed, so the function fails, and AWS calls it again.
	 */
	private static class ScheduleFailedException extends IOException {

		private static final long serialVersionUID = 1L;

		private ScheduleFailedException(String message) {
			super(message);
		}
	}

	/**
	 * Does work on a schedule, as a <code>POST</code> to its path.
	 *
	 * @param path Path.
	 * @return Response JSON.
	 * @throws Exception If the work fails.
	 */
	private static ObjectNode schedule(String path) throws Exception {
		if (!Schedules.isSchedulePath(path)) {
			throw new ScheduleFailedException("Not the path of a schedule");
		}
		ObjectNode response;
		try {
			response = request("POST", path, new ArrayList<>(), new byte[0]);
		} catch (Exception ex) {
			LOGGER.log(Level.SEVERE, "Failed to call " + path + " on its schedule", ex);
			throw new ScheduleFailedException("Failed to call " + path + " on its schedule");
		}
		int status = response.path("statusCode").asInt();
		if ((status < 200) || (status > 299)) {
			throw new ScheduleFailedException("Work of " + path + " on its schedule answered " + status);
		}
		return errorResponse(204);
	}

	/**
	 * Services the request.
	 *
	 * @param input Event JSON.
	 * @return Response JSON.
	 * @throws Exception If fails to service.
	 */
	private ObjectNode service(InputStream input) throws Exception {

		// Read the event
		JsonNode event;
		try {
			event = mapper.readTree(input);
		} catch (RuntimeException ex) {
			LOGGER.warning("Event is not JSON");
			return errorResponse(400);
		}

		// Called on a schedule, only to keep the snapshot
		if (SCHEDULED_SOURCE.equals(event.path("source").asString(null))
				&& SCHEDULED_DETAIL_TYPE.equals(event.path("detail-type").asString(null))) {
			return errorResponse(204);
		}

		// Called on a schedule, to do its work. A request has no such field
		String due = event.path(Schedules.EVENT_FIELD).asString(null);
		if ((due != null) && !event.has("requestContext")) {
			return schedule(due);
		}

		JsonNode http = event.path("requestContext").path("http");
		String method = http.path("method").asString(null);
		String rawPath = event.path("rawPath").asString(null);
		if ((method == null) || (rawPath == null) || (!rawPath.startsWith("/"))) {
			LOGGER.warning("Event is not a function URL request");
			return errorResponse(400);
		}
		String query = event.path("rawQueryString").asString("");
		String requestUri = query.isEmpty() ? rawPath : rawPath + "?" + query;

		// With webhooks, one function URL is public, so only what came through
		// CloudFront, and by the right door, is serviced
		if (!isAllowed(event, rawPath)) {
			LOGGER.warning("Refused a request not through CloudFront, or not for a webhook");
			return errorResponse(403);
		}

		// Work on a schedule is never for a request, as its endpoint does not check
		// who called
		if (Schedules.isRefused(rawPath)) {
			LOGGER.warning("Refused a request to a path starting with " + Schedules.PATH + ", which is only for work on a schedule");
			return errorResponse(403);
		}

		// Headers, with the cookies put back as one header
		List<NonMaterialisedHttpHeader> headers = new ArrayList<>();
		for (Map.Entry<String, JsonNode> header : event.path("headers").properties()) {
			if (FrontDoor.DOOR_HEADER.equalsIgnoreCase(header.getKey())) {
				continue; // a secret, so never given to the application
			}
			addHeader(headers, header.getKey(), header.getValue().asString(""));
		}
		JsonNode cookies = event.path("cookies");
		if (cookies.isArray() && (cookies.size() > 0)) {
			StringBuilder cookie = new StringBuilder();
			for (JsonNode value : cookies) {
				if (cookie.length() > 0) {
					cookie.append("; ");
				}
				cookie.append(value.asString(""));
			}
			addHeader(headers, "cookie", cookie.toString());
		}

		// Entity
		String body = event.path("body").asString(null);
		byte[] entity;
		if (body == null) {
			entity = new byte[0];
		} else if (event.path("isBase64Encoded").asBoolean(false)) {
			entity = Base64.getDecoder().decode(body);
		} else {
			entity = body.getBytes(StandardCharsets.UTF_8);
		}

		return request(method, requestUri, headers, entity);
	}

	/**
	 * Has the application service a request.
	 *
	 * @param method     Method.
	 * @param requestUri Path, with its query.
	 * @param headers    Headers.
	 * @param entity     Body.
	 * @return Response JSON.
	 * @throws Exception If fails to service.
	 */
	private static ObjectNode request(String method, String requestUri, List<NonMaterialisedHttpHeader> headers,
			byte[] entity) throws Exception {
		Instance running = getInstance();
		HttpMethod httpMethod = HttpMethod.getHttpMethod(method);
		FunctionUrlResponseWriter writer = new FunctionUrlResponseWriter(bufferPool);
		ProcessAwareServerHttpConnectionManagedObject<ByteBuffer> connection = new ProcessAwareServerHttpConnectionManagedObject<>(
				running.server.location, true, () -> httpMethod, () -> requestUri, HttpVersion.HTTP_1_1,
				new Headers(headers), new Bytes(entity), null, null, false, writer, bufferPool);
		running.server.input.service(connection, connection.getServiceFlowCallback());

		// Provide the response
		FunctionUrlResponseWriter.Response result = writer.await(MAX_WAIT_SECONDS, TimeUnit.SECONDS);
		if (result == null) {
			LOGGER.severe("No response within " + MAX_WAIT_SECONDS + " seconds");
			return errorResponse(500);
		}
		if (result.body.length > MAX_BODY_BYTES) {
			LOGGER.severe("Response body of " + result.body.length + " bytes is over the " + MAX_BODY_BYTES
					+ " Lambda allows. Send large files directly from storage.");
			return errorResponse(500);
		}
		ObjectNode response = mapper.createObjectNode();
		response.put("statusCode", result.statusCode);
		ObjectNode responseHeaders = response.putObject("headers");
		result.headers.forEach(responseHeaders::put);
		if (!result.cookies.isEmpty()) {
			ArrayNode responseCookies = response.putArray("cookies");
			result.cookies.forEach(responseCookies::add);
		}
		if (result.body.length > 0) {
			response.put("body", Base64.getEncoder().encodeToString(result.body));
			response.put("isBase64Encoded", true);
		}
		return response;
	}

	/**
	 * Indicates if the request may be serviced, by the secret CloudFront sent with
	 * it.
	 *
	 * @param event Event.
	 * @param path  Path of the request.
	 * @return <code>true</code> if it may.
	 */
	private static boolean isAllowed(JsonNode event, String path) {
		String key = doorKey.get();
		if (key == null) {
			return true; // no webhooks, so nothing is public
		}
		if (key.isBlank()) {
			return false; // never open for want of a key
		}
		String door = null;
		for (Map.Entry<String, JsonNode> header : event.path("headers").properties()) {
			if (FrontDoor.DOOR_HEADER.equalsIgnoreCase(header.getKey())) {
				door = header.getValue().asString("");
			}
		}
		if (door == null) {
			return false;
		}
		if (isSame(door, FrontDoor.WEBHOOK_DOOR + key)) {
			return FrontDoor.isWebhookPath(path);
		}
		return isSame(door, FrontDoor.SIGNED_DOOR + key);
	}

	/**
	 * Compares in the same time whatever the difference, so a secret cannot be
	 * worked out from how long it takes.
	 */
	private static boolean isSame(String given, String expected) {
		return MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Creates a response with only a status.
	 *
	 * @param statusCode Status code.
	 * @return Response JSON.
	 */
	private static ObjectNode errorResponse(int statusCode) {
		ObjectNode response = mapper.createObjectNode();
		response.put("statusCode", statusCode);
		return response;
	}

	/**
	 * Adds a request header.
	 *
	 * @param headers Headers.
	 * @param name    Name.
	 * @param value   Value.
	 */
	private static void addHeader(List<NonMaterialisedHttpHeader> headers, String name, String value) {
		HttpHeader header = new SerialisableHttpHeader(name, value);
		headers.add(new NonMaterialisedHttpHeader() {

			@Override
			public CharSequence getName() {
				return header.getName();
			}

			@Override
			public HttpHeader materialiseHttpHeader() {
				return header;
			}
		});
	}

	/**
	 * Request headers.
	 */
	private static class Headers implements NonMaterialisedHttpHeaders {

		private final List<NonMaterialisedHttpHeader> headers;

		private Headers(List<NonMaterialisedHttpHeader> headers) {
			this.headers = headers;
		}

		@Override
		public Iterator<NonMaterialisedHttpHeader> iterator() {
			return this.headers.iterator();
		}

		@Override
		public int length() {
			return this.headers.size();
		}
	}

	/**
	 * Request entity.
	 */
	private static class Bytes implements ByteSequence {

		private final byte[] bytes;

		private Bytes(byte[] bytes) {
			this.bytes = bytes;
		}

		@Override
		public byte byteAt(int index) {
			return this.bytes[index];
		}

		@Override
		public int length() {
			return this.bytes.length;
		}
	}

}
