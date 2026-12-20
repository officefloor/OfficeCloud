package net.officefloor.cloud.cognito.test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import net.officefloor.cloud.cognito.provider.SignInProvider;

/**
 * <p>
 * A page standing in for Cognito's hosted sign in and the third party
 * provider, such as Google, so a person or Playwright can sign in through a
 * provider locally, in a browser.
 * <p>
 * It lists the test users to sign in as. Choosing one returns the browser to
 * the application's callback, as Cognito would, through
 * {@link LocalHostedLogin}. Serve it on the application's own origin, such as
 * with <code>LocalFunctionUrl.Configuration.route</code>, so one certificate
 * covers both.
 *
 * @author Daniel Sagenschneider
 */
public class LocalSignInPage implements HttpHandler {

	/**
	 * Largest form accepted.
	 */
	private static final int MAX_FORM_BYTES = 16 * 1024;

	/**
	 * Signs in as a test user, given the address the browser was sent to and the
	 * user, answering where the browser returns to.
	 */
	private final java.util.function.BinaryOperator<String> signIn;

	private final String authorizeEndpoint;

	private final List<String> usernames;

	/**
	 * Label of each provider that may be signed in with, by its name in the user
	 * pool.
	 */
	private final Map<String, String> labels;

	/**
	 * Instantiate.
	 *
	 * @param cognito           {@link CognitoExtension} that signs in.
	 * @param authorizeEndpoint Address the browser is sent to, to sign in.
	 * @param usernames         Test users to offer.
	 * @param providers         {@link SignInProvider} instances, each naming
	 *                          itself on the page as its plug in says.
	 */
	public LocalSignInPage(CognitoExtension cognito, String authorizeEndpoint, List<String> usernames,
			List<SignInProvider> providers) {
		this(cognito::signInAt, authorizeEndpoint, usernames, labels(providers));
	}

	/**
	 * Instantiate.
	 *
	 * @param signIn            Signs in as a test user, given the address the
	 *                          browser was sent to and the user, answering where
	 *                          the browser returns to, such as
	 *                          {@link LocalHostedLogin#signInAt(String, String)}.
	 * @param authorizeEndpoint Address the browser is sent to, to sign in.
	 * @param usernames         Test users to offer.
	 * @param labels            Label of each provider, by its name in the user
	 *                          pool, as its plug in names it.
	 */
	public LocalSignInPage(java.util.function.BinaryOperator<String> signIn, String authorizeEndpoint,
			List<String> usernames, Map<String, String> labels) {
		this.signIn = signIn;
		this.authorizeEndpoint = authorizeEndpoint;
		this.usernames = List.copyOf(usernames);
		this.labels = Map.copyOf(labels);
	}

	private static Map<String, String> labels(List<SignInProvider> providers) {
		Map<String, String> labels = new HashMap<>();
		for (SignInProvider provider : providers) {
			labels.put(provider.getName(), provider.getLabel());
		}
		return labels;
	}

	@Override
	public void handle(HttpExchange exchange) throws IOException {
		try {
			switch (exchange.getRequestMethod()) {
			case "GET":
				this.page(exchange);
				break;
			case "POST":
				this.signIn(exchange);
				break;
			default:
				send(exchange, 405, "text/plain", "Method not allowed");
			}
		} catch (IllegalArgumentException ex) {
			send(exchange, 400, "text/plain", "Not a valid sign in");
		} finally {
			exchange.close();
		}
	}

	/**
	 * Shows the users to sign in as.
	 */
	private void page(HttpExchange exchange) throws IOException {
		String query = exchange.getRequestURI().getRawQuery();
		if (query == null) {
			throw new IllegalArgumentException("No sign in request");
		}
		String authorizeUrl = this.authorizeEndpoint + "?" + query;
		String name = LocalHostedLogin.queryParameters(authorizeUrl).getOrDefault("identity_provider", "");
		String provider = this.labels.get(name);
		if (provider == null) {
			throw new IllegalArgumentException("Not a provider of the application");
		}
		String action = exchange.getRequestURI().getRawPath();
		StringBuilder html = new StringBuilder();
		html.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
				.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
				.append("<title>Local sign in</title></head><body>");
		html.append("<h1>Sign in with ").append(escape(provider)).append("</h1>");
		html.append("<p>This page stands in for ").append(escape(provider))
				.append(" while the application is tried on this computer. Once released, people sign in with ")
				.append(escape(provider)).append(" itself.</p>");
		html.append(this.usernames.isEmpty() ? "<p>There are no test users yet. They are in the seed data.</p>"
				: "<p>Choose the test user to sign in as.</p>");
		html.append("<form method=\"post\" action=\"").append(escape(action)).append("\">");
		html.append("<input type=\"hidden\" name=\"authorize\" value=\"").append(escape(authorizeUrl)).append("\">");
		for (String username : this.usernames) {
			html.append("<p><button type=\"submit\" name=\"username\" value=\"").append(escape(username))
					.append("\">Continue as ").append(escape(username)).append("</button></p>");
		}
		html.append("</form></body></html>");
		send(exchange, 200, "text/html; charset=utf-8", html.toString());
	}

	/**
	 * Signs in as the chosen user, returning the browser to the application.
	 */
	private void signIn(HttpExchange exchange) throws IOException {
		Map<String, String> form = readForm(exchange);
		String username = form.get("username");
		String authorizeUrl = form.get("authorize");
		if ((username == null) || !this.usernames.contains(username) || (authorizeUrl == null)) {
			throw new IllegalArgumentException("Not a valid sign in");
		}
		String returnTo = this.signIn.apply(authorizeUrl, username);
		exchange.getResponseHeaders().set("Location", returnTo);
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.sendResponseHeaders(303, -1);
	}

	static Map<String, String> readForm(HttpExchange exchange) throws IOException {
		byte[] body;
		try (InputStream input = exchange.getRequestBody()) {
			body = input.readNBytes(MAX_FORM_BYTES + 1);
		}
		if (body.length > MAX_FORM_BYTES) {
			throw new IllegalArgumentException("Form too large");
		}
		Map<String, String> form = new HashMap<>();
		for (String pair : new String(body, StandardCharsets.UTF_8).split("&")) {
			int equals = pair.indexOf('=');
			if (equals > 0) {
				form.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
						URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
			}
		}
		return form;
	}

	static void send(HttpExchange exchange, int status, String contentType, String content)
			throws IOException {
		byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", contentType);
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.sendResponseHeaders(status, bytes.length);
		try (OutputStream output = exchange.getResponseBody()) {
			output.write(bytes);
		}
	}

	private static String escape(String text) {
		StringBuilder escaped = new StringBuilder(text.length());
		for (char character : text.toCharArray()) {
			switch (character) {
			case '&' -> escaped.append("&amp;");
			case '<' -> escaped.append("&lt;");
			case '>' -> escaped.append("&gt;");
			case '"' -> escaped.append("&quot;");
			case '\'' -> escaped.append("&#39;");
			default -> escaped.append(character);
			}
		}
		return escaped.toString();
	}

}
