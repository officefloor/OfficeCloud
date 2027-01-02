package net.officefloor.cloud.awsemulator.lambda;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.Schedules;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * <p>
 * Local stand in for a Lambda function URL, as neither AWS Emulator nor the
 * Runtime Interface Emulator provide one.
 * <p>
 * It is a real HTTPS server on <code>127.0.0.1</code>, with a self signed
 * certificate made for the run. Each request is turned into a function URL
 * event, payload version 2.0, passed to the function, and the response turned
 * back into a real HTTP response. So browsers and HTTP clients test the
 * application as on AWS, including <code>Secure</code> and
 * <code>__Host-</code> cookies.
 * <p>
 * It can also play CloudFront's part: serving a built front end from a
 * directory, and sending only the function's paths, such as
 * <code>/auth/</code> and <code>/api/</code>, to the function.
 *
 * @author Daniel Sagenschneider
 */
public class LocalFunctionUrl implements AutoCloseable {

	/**
	 * {@link Logger}.
	 */
	private static final Logger LOGGER = Logger.getLogger(LocalFunctionUrl.class.getName());

	/**
	 * {@link ObjectMapper}.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Formats the request time as a function URL event does.
	 */
	private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter
			.ofPattern("dd/MMM/yyyy:HH:mm:ss Z", Locale.ENGLISH).withZone(ZoneOffset.UTC);

	/**
	 * Longest between calls of work on a schedule.
	 */
	private static final Duration MAX_INTERVAL = Duration.ofMinutes(1);

	/**
	 * Configures the {@link LocalFunctionUrl}.
	 */
	public static class Configuration {

		private final FunctionInvoker function;

		private Path frontEnd = null;

		private final List<String> functionPaths = new ArrayList<>();

		private boolean isContentHashRequired = true;

		private int port = 0;

		private final Map<String, HttpHandler> routes = new java.util.LinkedHashMap<>();

		private final Map<String, Duration> schedules = new java.util.LinkedHashMap<>();

		private URI storageEndpoint = null;

		private TrustManager[] storageTrust = null;

		/**
		 * Instantiate.
		 *
		 * @param function {@link FunctionInvoker} for the function.
		 */
		public Configuration(FunctionInvoker function) {
			this.function = function;
		}

		/**
		 * Serves a built front end, as CloudFront does, sending only the given
		 * paths to the function. Other paths are files of the front end, with
		 * <code>index.html</code> for paths that are not a file.
		 *
		 * @param directory     Directory of the built front end.
		 * @param functionPaths Path prefixes for the function, such as
		 *                      <code>/auth/</code> and <code>/api/</code>.
		 * @return <code>this</code>.
		 */
		public Configuration frontEnd(Path directory, String... functionPaths) {
			this.frontEnd = directory;
			this.functionPaths.addAll(List.of(functionPaths));
			return this;
		}

		/**
		 * Specifies whether <code>POST</code> and <code>PUT</code> requests must
		 * carry the SHA 256 of their body in the <code>x-amz-content-sha256</code>
		 * header. CloudFront signs requests to a function URL through origin access
		 * control, and Lambda refuses unsigned bodies, so on AWS they must. A
		 * <code>DELETE</code> with a body is refused too, as on AWS its signature
		 * does not match even with the header. On by default, so tests find a front
		 * end that forgets. Never required of a webhook, a path starting with
		 * {@link FrontDoor#WEBHOOK_PATH}, as on AWS.
		 *
		 * @param isContentHashRequired Whether required.
		 * @return <code>this</code>.
		 */
		public Configuration contentHashRequired(boolean isContentHashRequired) {
			this.isContentHashRequired = isContentHashRequired;
			return this;
		}

		/**
		 * Serves a path from a local stand in, such as the page of a sign in
		 * provider, on the same origin, so one certificate covers it.
		 *
		 * @param path    Path prefix, such as <code>/.local/signin/</code>.
		 * @param handler {@link HttpHandler} for requests under the path.
		 * @return <code>this</code>.
		 */
		public Configuration route(String path, HttpHandler handler) {
			if ((path == null) || !path.startsWith("/") || !path.endsWith("/") || path.equals("/")) {
				throw new IllegalArgumentException("Route must be a path below the root, ending with /: " + path);
			}
			this.routes.put(path, handler);
			return this;
		}

		/**
		 * Calls work on a schedule by a timer, in place of the rule in AWS. It is
		 * called each minute, should its interval be longer, so a person trying the
		 * application sees its work done. Work is safe to do more often, as AWS may
		 * call it twice.
		 *
		 * @param path     Path, starting with {@link Schedules#PATH}.
		 * @param interval Interval on AWS.
		 * @return <code>this</code>.
		 */
		public Configuration schedule(String path, Duration interval) {
			if (!Schedules.isSchedulePath(path)) {
				throw new IllegalArgumentException("Not the path of a schedule: " + path);
			}
			this.schedules.put(path, (interval.compareTo(MAX_INTERVAL) > 0) ? MAX_INTERVAL : interval);
			return this;
		}

		/**
		 * <p>
		 * Serves AWS Emulator's S3 on this origin, under {@link #STORAGE_PATH}, and
		 * points the addresses the function gives out for it there.
		 * <p>
		 * AWS Emulator refuses a browser's request to S3 from another site, which
		 * S3 allows through a bucket's CORS rules. Serving it on the same origin lets
		 * a browser upload and download files directly, as it does in AWS. Only the
		 * request's method, path, query, body and S3 headers are passed on, never
		 * the browser's cookies. It also saves trusting the emulator's certificate
		 * in the browser.
		 *
		 * @param endpoint      Endpoint of AWS Emulator, such as
		 *                      <code>https://127.0.0.1:9297</code>.
		 * @param trustManagers {@link TrustManager} instances trusting the
		 *                      emulator.
		 * @return <code>this</code>.
		 */
		public Configuration storage(URI endpoint, TrustManager[] trustManagers) {
			this.storageEndpoint = endpoint;
			this.storageTrust = trustManagers;
			return this;
		}

		/**
		 * Specifies the port to listen on, on loopback only, such as for a person
		 * to keep a bookmark. By default any free port.
		 *
		 * @param port Port, or <code>0</code> for any free port.
		 * @return <code>this</code>.
		 */
		public Configuration port(int port) {
			if ((port < 0) || (port > 65535)) {
				throw new IllegalArgumentException("Invalid port " + port);
			}
			this.port = port;
			return this;
		}
	}

	/**
	 * Path AWS Emulator's S3 is served under, when
	 * {@link Configuration#storage} is given.
	 */
	public static final String STORAGE_PATH = "/.local/s3/";

	/**
	 * Request headers passed on to S3: only those S3 uses, never cookies or the
	 * browser's site headers.
	 */
	private static final java.util.Set<String> STORAGE_REQUEST_HEADERS = java.util.Set.of("content-type",
			"content-md5", "range", "if-match", "if-none-match", "if-modified-since", "if-unmodified-since");

	/**
	 * Response headers not passed back, as the server sets them.
	 */
	private static final java.util.Set<String> STORAGE_RESPONSE_SKIP = java.util.Set.of("connection", "content-length",
			"transfer-encoding", "keep-alive", "date");

	/**
	 * {@link Configuration}.
	 */
	private final Configuration configuration;

	/**
	 * Client to AWS Emulator's S3, when served on this origin.
	 */
	private final java.net.http.HttpClient storageClient;

	/**
	 * {@link HttpsServer}.
	 */
	private final HttpsServer server;

	/**
	 * {@link ExecutorService} for the server.
	 */
	private final ExecutorService executor;

	/**
	 * Timer of the work on a schedule, or <code>null</code> if none.
	 */
	private final ScheduledExecutorService timer;

	/**
	 * Trust for the certificate.
	 */
	private final TrustManager[] trustManagers;

	/**
	 * Starts the local function URL.
	 *
	 * @param configuration {@link Configuration}.
	 * @throws Exception If fails to start.
	 */
	public LocalFunctionUrl(Configuration configuration) throws Exception {
		this.configuration = configuration;

		// Self signed certificate for this run, its password only in memory
		char[] password = new char[32];
		SecureRandom random = new SecureRandom();
		for (int i = 0; i < password.length; i++) {
			password[i] = (char) ('a' + random.nextInt(26));
		}
		KeyStore keyStore = createKeyStore(password);
		KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		keys.init(keyStore, password);
		TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
		trust.init(keyStore);
		this.trustManagers = trust.getTrustManagers();
		SSLContext ssl = SSLContext.getInstance("TLS");
		ssl.init(keys.getKeyManagers(), null, null);

		// Start the server, on loopback only
		this.server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), configuration.port), 0);
		this.server.setHttpsConfigurator(new HttpsConfigurator(ssl));
		// A thread for each connection that needs one, as a secured connection holds
		// its thread until its first request. A browser opens spare connections it
		// may never use, so a few threads would all be held, and a page's next
		// file would wait for ever. Idle threads end after a minute.
		this.executor = Executors.newCachedThreadPool((runnable) -> {
			Thread thread = new Thread(runnable, "Local function URL");
			thread.setDaemon(true);
			return thread;
		});
		this.server.setExecutor(this.executor);
		this.server.createContext("/", this::handle);
		for (Map.Entry<String, HttpHandler> route : configuration.routes.entrySet()) {
			this.server.createContext(route.getKey(), route.getValue());
		}
		if (configuration.storageEndpoint != null) {
			SSLContext storageSsl = SSLContext.getInstance("TLS");
			storageSsl.init(null, configuration.storageTrust, null);
			this.storageClient = java.net.http.HttpClient.newBuilder().sslContext(storageSsl)
					.followRedirects(java.net.http.HttpClient.Redirect.NEVER).build();
			this.server.createContext(STORAGE_PATH, this::serveStorage);
		} else {
			this.storageClient = null;
		}
		this.server.start();

		// Work on a schedule, each call waiting for the last to end
		if (configuration.schedules.isEmpty()) {
			this.timer = null;
		} else {
			this.timer = Executors.newSingleThreadScheduledExecutor((runnable) -> {
				Thread thread = new Thread(runnable, "Local schedule");
				thread.setDaemon(true);
				return thread;
			});
			configuration.schedules.forEach((path, interval) -> this.timer.scheduleWithFixedDelay(() -> {
				try {
					this.callSchedule(path);
				} catch (Exception ex) {
					LOGGER.log(Level.WARNING, "Work on a schedule failed: " + ex.getMessage());
				}
			}, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS));
		}
	}

	/**
	 * Calls work on a schedule now, such as for a test, as its path is refused to
	 * a request.
	 *
	 * @param path Path, starting with {@link Schedules#PATH}.
	 * @throws Exception If the work fails.
	 */
	public void callSchedule(String path) throws Exception {
		ObjectNode event = mapper.createObjectNode();
		event.put(Schedules.EVENT_FIELD, path);
		JsonNode response = mapper.readTree(this.configuration.function.invoke(event.toString()));
		if (response.has("errorType") || response.has("errorMessage")) {
			throw new IOException(response.path("errorMessage").asString("Failed to call " + path));
		}
	}

	/**
	 * Obtains the address of the function URL.
	 *
	 * @return Address, such as <code>https://localhost:12345</code>.
	 */
	public URI getUrl() {
		return URI.create("https://localhost:" + this.server.getAddress().getPort());
	}

	/**
	 * Obtains the {@link TrustManager} instances trusting this run's certificate.
	 *
	 * @return {@link TrustManager} instances.
	 */
	public TrustManager[] getTrustManagers() {
		return this.trustManagers;
	}

	/**
	 * Obtains a {@link SSLContext} for clients trusting this run's certificate.
	 *
	 * @return {@link SSLContext}.
	 * @throws Exception If fails to create.
	 */
	public SSLContext getSslContext() throws Exception {
		SSLContext ssl = SSLContext.getInstance("TLS");
		ssl.init(null, this.trustManagers, null);
		return ssl;
	}

	/**
	 * Creates the key store with a self signed certificate for
	 * <code>localhost</code>, using the JDK's <code>keytool</code>.
	 *
	 * @param password Password.
	 * @return {@link KeyStore}.
	 * @throws Exception If fails to create.
	 */
	private static KeyStore createKeyStore(char[] password) throws Exception {
		Path directory = Files.createTempDirectory("officecloud-function-url");
		Path file = directory.resolve("local.p12");
		try {
			String keytool = Paths.get(System.getProperty("java.home"), "bin", "keytool").toString();
			ProcessBuilder builder = new ProcessBuilder(keytool, "-genkeypair", "-alias", "local", "-keyalg", "EC",
					"-groupname", "secp256r1", "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1",
					"-validity", "2", "-storetype", "PKCS12", "-keystore", file.toString(), "-storepass:env",
					"OFFICECLOUD_STORE_PASSWORD").redirectErrorStream(true)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.environment().put("OFFICECLOUD_STORE_PASSWORD", new String(password)); // not on command line
			Process process = builder.start();
			process.getOutputStream().close();
			if (process.waitFor() != 0) {
				throw new IllegalStateException("Failed to create certificate for the local function URL");
			}
			KeyStore keyStore = KeyStore.getInstance("PKCS12");
			try (InputStream input = Files.newInputStream(file)) {
				keyStore.load(input, password);
			}
			return keyStore;
		} finally {
			Files.deleteIfExists(file);
			Files.deleteIfExists(directory);
		}
	}

	/**
	 * Handles a request.
	 *
	 * @param exchange {@link HttpExchange}.
	 */
	private void handle(HttpExchange exchange) throws IOException {
		try (exchange) {
			String path = exchange.getRequestURI().getRawPath();

			// Front end, as CloudFront does
			if ((this.configuration.frontEnd != null)
					&& this.configuration.functionPaths.stream().noneMatch(path::startsWith)) {
				this.serveFrontEnd(exchange, path);
				return;
			}

			// Bodies of POST and PUT must be signed, as through CloudFront
			byte[] body = exchange.getRequestBody().readAllBytes();
			String method = exchange.getRequestMethod();
			if (this.configuration.isContentHashRequired && ("POST".equals(method) || "PUT".equals(method))
					&& !FrontDoor.isWebhookPath(path)) { // webhooks have their own function URL, unsigned
				String hash = exchange.getRequestHeaders().getFirst("x-amz-content-sha256");
				if ((hash == null) || !hash.equalsIgnoreCase(sha256(body))) {
					LOGGER.warning(method + " without the SHA 256 of its body in x-amz-content-sha256, which "
							+ "CloudFront needs to sign the request to the function URL");
					exchange.sendResponseHeaders(403, -1);
					return;
				}
			}

			// A DELETE with a body is refused through CloudFront, even with its hash
			if (this.configuration.isContentHashRequired && "DELETE".equals(method) && (body.length > 0)) {
				LOGGER.warning("DELETE with a body, which CloudFront's signed request to the function URL refuses. "
						+ "Name what to delete in the path");
				exchange.sendResponseHeaders(403, -1);
				return;
			}

			// Function
			JsonNode response;
			try {
				response = mapper.readTree(this.configuration.function.invoke(this.event(exchange, body).toString()));
			} catch (Exception ex) {
				LOGGER.log(Level.WARNING, "Failed to invoke function", ex);
				exchange.sendResponseHeaders(502, -1);
				return;
			}
			this.respond(exchange, response);
		}
	}

	/**
	 * Creates the function URL event for the request.
	 *
	 * @param exchange {@link HttpExchange}.
	 * @return Event.
	 * @throws IOException If fails to read the request.
	 */
	private ObjectNode event(HttpExchange exchange, byte[] body) throws IOException {
		URI uri = exchange.getRequestURI();
		String host = exchange.getRequestHeaders().getFirst("Host");
		Instant now = Instant.now();

		ObjectNode event = mapper.createObjectNode();
		event.put("version", "2.0");
		event.put("routeKey", "$default");
		event.put("rawPath", uri.getRawPath());
		event.put("rawQueryString", (uri.getRawQuery() == null) ? "" : uri.getRawQuery());

		// Headers, lower case, repeated values joined, cookies apart
		ObjectNode headers = event.putObject("headers");
		List<String> cookies = new ArrayList<>();
		for (Map.Entry<String, List<String>> header : exchange.getRequestHeaders().entrySet()) {
			String name = header.getKey().toLowerCase(Locale.ROOT);
			if ("cookie".equals(name)) {
				for (String value : header.getValue()) {
					for (String cookie : value.split(";")) {
						if (!cookie.isBlank()) {
							cookies.add(cookie.trim());
						}
					}
				}
			} else {
				headers.put(name, String.join(",", header.getValue()));
			}
		}
		headers.put("x-forwarded-proto", "https");
		headers.put("x-forwarded-port", String.valueOf(this.server.getAddress().getPort()));
		headers.put("x-forwarded-for", exchange.getRemoteAddress().getAddress().getHostAddress());
		if (!cookies.isEmpty()) {
			cookies.forEach(event.putArray("cookies")::add);
		}

		// Request context
		ObjectNode context = event.putObject("requestContext");
		context.put("accountId", "anonymous");
		context.put("apiId", "local");
		context.put("domainName", (host == null) ? "localhost" : host);
		context.put("domainPrefix", "local");
		ObjectNode http = context.putObject("http");
		http.put("method", exchange.getRequestMethod());
		http.put("path", uri.getRawPath());
		http.put("protocol", "HTTP/1.1");
		http.put("sourceIp", exchange.getRemoteAddress().getAddress().getHostAddress());
		http.put("userAgent", String.valueOf(exchange.getRequestHeaders().getFirst("User-Agent")));
		context.put("requestId", UUID.randomUUID().toString());
		context.put("routeKey", "$default");
		context.put("stage", "$default");
		context.put("time", TIME_FORMAT.format(now));
		context.put("timeEpoch", now.toEpochMilli());

		// Body, as text when it is text, otherwise base64
		if (body.length > 0) {
			String text = isText(exchange.getRequestHeaders().getFirst("Content-Type")) ? utf8(body) : null;
			if (text != null) {
				event.put("body", text);
				event.put("isBase64Encoded", false);
			} else {
				event.put("body", Base64.getEncoder().encodeToString(body));
				event.put("isBase64Encoded", true);
			}
		} else {
			event.put("isBase64Encoded", false);
		}
		return event;
	}

	/**
	 * Sends the function's response.
	 *
	 * @param exchange {@link HttpExchange}.
	 * @param response Function response.
	 * @throws IOException If fails to send.
	 */
	private void respond(HttpExchange exchange, JsonNode response) throws IOException {

		// A failed function answers 502, as a function URL does
		if (response.has("errorType") || response.has("errorMessage")) {
			exchange.sendResponseHeaders(502, -1);
			return;
		}

		// Without a status code, the whole response is a JSON body
		if (!response.has("statusCode")) {
			byte[] body = response.toString().getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			return;
		}

		for (Map.Entry<String, JsonNode> header : response.path("headers").properties()) {
			exchange.getResponseHeaders().add(header.getKey(), header.getValue().asString(""));
		}
		for (JsonNode cookie : response.path("cookies")) {
			exchange.getResponseHeaders().add("Set-Cookie", cookie.asString(""));
		}
		String bodyText = response.path("body").asString(null);
		byte[] body = (bodyText == null) ? new byte[0]
				: response.path("isBase64Encoded").asBoolean(false) ? Base64.getDecoder().decode(bodyText)
						: bodyText.getBytes(StandardCharsets.UTF_8);
		if ((body.length > 0) && (this.configuration.storageEndpoint != null)
				&& isText(exchange.getResponseHeaders().getFirst("Content-Type"))) {
			// Addresses of S3 given out by the function, served on this origin
			body = new String(body, StandardCharsets.UTF_8)
					.replace(storageBase(this.configuration.storageEndpoint), this.getUrl().toString() + STORAGE_PATH)
					.getBytes(StandardCharsets.UTF_8);
		}
		int status = response.path("statusCode").asInt(200);
		exchange.sendResponseHeaders(status, (body.length == 0) ? -1 : body.length);
		if (body.length > 0) {
			exchange.getResponseBody().write(body);
		}
	}

	/**
	 * Obtains the base of the addresses of AWS Emulator's S3.
	 *
	 * @param endpoint Endpoint of AWS Emulator.
	 * @return Base, ending with <code>/</code>.
	 */
	private static String storageBase(URI endpoint) {
		String base = endpoint.toString();
		return base.endsWith("/") ? base : base + "/";
	}

	/**
	 * Passes a browser's request on to AWS Emulator's S3, as on the same site.
	 *
	 * @param exchange {@link HttpExchange}.
	 * @throws IOException If fails to pass on.
	 */
	private void serveStorage(HttpExchange exchange) throws IOException {
		try {
			URI requested = exchange.getRequestURI();
			String rawPath = requested.getRawPath().substring(STORAGE_PATH.length() - 1);
			String rawQuery = requested.getRawQuery();
			URI target = URI.create(storageBase(this.configuration.storageEndpoint) + rawPath.substring(1)
					+ ((rawQuery == null) ? "" : "?" + rawQuery));

			// Only the method, body and headers S3 uses
			byte[] body = exchange.getRequestBody().readAllBytes();
			java.net.http.HttpRequest.Builder request = java.net.http.HttpRequest.newBuilder(target)
					.method(exchange.getRequestMethod(), (body.length == 0) ? java.net.http.HttpRequest.BodyPublishers.noBody()
							: java.net.http.HttpRequest.BodyPublishers.ofByteArray(body));
			for (Map.Entry<String, List<String>> header : exchange.getRequestHeaders().entrySet()) {
				String name = header.getKey().toLowerCase(Locale.ROOT);
				if (STORAGE_REQUEST_HEADERS.contains(name) || name.startsWith("x-amz-")) {
					for (String value : header.getValue()) {
						request.header(header.getKey(), value);
					}
				}
			}
			java.net.http.HttpResponse<byte[]> response = this.storageClient.send(request.build(),
					java.net.http.HttpResponse.BodyHandlers.ofByteArray());

			// Back to the browser
			for (Map.Entry<String, List<String>> header : response.headers().map().entrySet()) {
				if (!STORAGE_RESPONSE_SKIP.contains(header.getKey().toLowerCase(Locale.ROOT))) {
					for (String value : header.getValue()) {
						exchange.getResponseHeaders().add(header.getKey(), value);
					}
				}
			}
			byte[] content = "HEAD".equals(exchange.getRequestMethod()) ? new byte[0] : response.body();
			exchange.sendResponseHeaders(response.statusCode(), (content.length == 0) ? -1 : content.length);
			if (content.length > 0) {
				exchange.getResponseBody().write(content);
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			exchange.sendResponseHeaders(502, -1);
		} catch (IOException | RuntimeException ex) {
			LOGGER.log(Level.WARNING, "Failed to pass request on to S3", ex);
			exchange.sendResponseHeaders(502, -1);
		} finally {
			exchange.close();
		}
	}

	/**
	 * Serves a file of the front end.
	 *
	 * @param exchange {@link HttpExchange}.
	 * @param path     Request path.
	 * @throws IOException If fails to serve.
	 */
	private void serveFrontEnd(HttpExchange exchange, String path) throws IOException {
		Path root = this.configuration.frontEnd.toAbsolutePath().normalize();
		Path file = root.resolve(path.substring(1)).normalize();
		if (!file.startsWith(root) || !Files.isRegularFile(file)) {
			file = root.resolve("index.html");
		}
		if (!Files.isRegularFile(file)) {
			exchange.sendResponseHeaders(404, -1);
			return;
		}
		String contentType = Files.probeContentType(file);
		if (contentType != null) {
			exchange.getResponseHeaders().add("Content-Type", contentType);
		}
		byte[] content = Files.readAllBytes(file);
		exchange.sendResponseHeaders(200, (content.length == 0) ? -1 : content.length);
		if (content.length > 0) {
			exchange.getResponseBody().write(content);
		}
	}

	/**
	 * Calculates the SHA 256 of a body, as hexadecimal.
	 *
	 * @param body Body.
	 * @return SHA 256 as hexadecimal.
	 */
	public static String sha256(byte[] body) {
		try {
			return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(body));
		} catch (java.security.NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 not available", ex);
		}
	}

	/**
	 * Determines whether a function URL sends the body as text.
	 *
	 * @param contentType <code>Content-Type</code>.
	 * @return <code>true</code> if text.
	 */
	private static boolean isText(String contentType) {
		if (contentType == null) {
			return false;
		}
		String type = contentType.toLowerCase(Locale.ROOT);
		return type.startsWith("text/") || type.contains("json") || type.contains("xml")
				|| type.contains("javascript") || type.startsWith("application/x-www-form-urlencoded");
	}

	/**
	 * Decodes UTF-8 strictly.
	 *
	 * @param bytes Bytes.
	 * @return Text, or <code>null</code> if not UTF-8.
	 */
	private static String utf8(byte[] bytes) {
		try {
			return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
		} catch (CharacterCodingException ex) {
			return null;
		}
	}

	/*
	 * ===================== AutoCloseable ======================
	 */

	@Override
	public void close() {
		if (this.timer != null) {
			this.timer.shutdownNow();
		}
		this.server.stop(0);
		this.executor.shutdownNow();
	}

}
