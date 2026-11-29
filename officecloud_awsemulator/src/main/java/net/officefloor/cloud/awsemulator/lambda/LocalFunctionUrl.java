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
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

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
	 * Configures the {@link LocalFunctionUrl}.
	 */
	public static class Configuration {

		private final FunctionInvoker function;

		private Path frontEnd = null;

		private final List<String> functionPaths = new ArrayList<>();

		private boolean isContentHashRequired = true;

		private int port = 0;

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
		 * control, and Lambda refuses unsigned bodies, so on AWS they must. On by
		 * default, so tests find a front end that forgets it.
		 *
		 * @param isContentHashRequired Whether required.
		 * @return <code>this</code>.
		 */
		public Configuration contentHashRequired(boolean isContentHashRequired) {
			this.isContentHashRequired = isContentHashRequired;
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
	 * {@link Configuration}.
	 */
	private final Configuration configuration;

	/**
	 * {@link HttpsServer}.
	 */
	private final HttpsServer server;

	/**
	 * {@link ExecutorService} for the server.
	 */
	private final ExecutorService executor;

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
		this.executor = Executors.newFixedThreadPool(4);
		this.server.setExecutor(this.executor);
		this.server.createContext("/", this::handle);
		this.server.start();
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
			if (this.configuration.isContentHashRequired && ("POST".equals(method) || "PUT".equals(method))) {
				String hash = exchange.getRequestHeaders().getFirst("x-amz-content-sha256");
				if ((hash == null) || !hash.equalsIgnoreCase(sha256(body))) {
					LOGGER.warning(method + " without the SHA 256 of its body in x-amz-content-sha256, which "
							+ "CloudFront needs to sign the request to the function URL");
					exchange.sendResponseHeaders(403, -1);
					return;
				}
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
		int status = response.path("statusCode").asInt(200);
		exchange.sendResponseHeaders(status, (body.length == 0) ? -1 : body.length);
		if (body.length > 0) {
			exchange.getResponseBody().write(body);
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
		this.server.stop(0);
		this.executor.shutdownNow();
	}

}
