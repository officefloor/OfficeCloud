package net.officefloor.cloud.cognito.test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import net.officefloor.cloud.cognito.CognitoLoginManagedObjectSource;
import net.officefloor.cloud.cognito.provider.SignInProvider;

/**
 * <p>
 * A page standing in for Cognito's hosted sign in and the third party
 * provider, such as Google, so a person or Playwright can sign in through a
 * provider locally, in a browser.
 * <p>
 * It lists the test users to sign in as, each with its roles, in a list that is
 * typed in to find one. The administrator is chosen to start with. Continuing
 * returns the browser to the application's callback, as Cognito would, through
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
	 * The page, but for the provider and the form of test users.
	 */
	private static final String PAGE = readPage();

	private static String readPage() {
		try (InputStream input = LocalSignInPage.class.getResourceAsStream("LocalSignInPage.html")) {
			return new String(input.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			throw new java.io.UncheckedIOException(ex);
		}
	}

	/**
	 * Signs in as a test user, given the address the browser was sent to and the
	 * user, answering where the browser returns to.
	 */
	private final java.util.function.BinaryOperator<String> signIn;

	private final String authorizeEndpoint;

	/**
	 * Roles of each test user, by user name, in the order offered.
	 */
	private final Map<String, List<String>> users;

	/**
	 * Role of an administrator, the first of whom is chosen to start with.
	 */
	private final String adminRole;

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
	 * @param users             Roles of each test user to offer, by user name,
	 *                          in the order to offer them.
	 * @param providers         {@link SignInProvider} instances, each naming
	 *                          itself on the page as its plug in says.
	 */
	public LocalSignInPage(CognitoExtension cognito, String authorizeEndpoint, Map<String, List<String>> users,
			List<SignInProvider> providers) {
		this(cognito::signInAt, authorizeEndpoint, users, CognitoLoginManagedObjectSource.DEFAULT_ADMIN_ROLE,
				labels(providers));
	}

	/**
	 * Instantiate.
	 *
	 * @param signIn            Signs in as a test user, given the address the
	 *                          browser was sent to and the user, answering where
	 *                          the browser returns to, such as
	 *                          {@link LocalHostedLogin#signInAt(String, String)}.
	 * @param authorizeEndpoint Address the browser is sent to, to sign in.
	 * @param users             Roles of each test user to offer, by user name,
	 *                          in the order to offer them.
	 * @param adminRole         Role of an administrator.
	 * @param labels            Label of each provider, by its name in the user
	 *                          pool, as its plug in names it.
	 */
	public LocalSignInPage(java.util.function.BinaryOperator<String> signIn, String authorizeEndpoint,
			Map<String, List<String>> users, String adminRole, Map<String, String> labels) {
		this.signIn = signIn;
		this.authorizeEndpoint = authorizeEndpoint;
		this.users = new LinkedHashMap<>(users);
		this.adminRole = adminRole;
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
		StringBuilder form = new StringBuilder();
		if (this.users.isEmpty()) {
			form.append("<p>There are no test users yet. They are in the seed data.</p>");
		} else {
			String start = this.users.entrySet().stream().filter((user) -> user.getValue().contains(this.adminRole))
					.map(Map.Entry::getKey).findFirst().orElseGet(() -> this.users.keySet().iterator().next());
			form.append("<form method=\"post\" action=\"").append(escape(action)).append("\">");
			form.append("<input type=\"hidden\" name=\"authorize\" value=\"").append(escape(authorizeUrl))
					.append("\">");
			form.append("<input type=\"hidden\" name=\"username\" id=\"chosen\" value=\"").append(escape(start))
					.append("\">");
			form.append("<label for=\"user\">Test user to sign in as</label><div class=\"choice\"><div class=\"box\">")
					.append("<input id=\"user\" type=\"text\" role=\"combobox\" aria-expanded=\"false\"")
					.append(" aria-controls=\"users\" aria-autocomplete=\"list\" aria-describedby=\"roles\"")
					.append(" autocomplete=\"off\" spellcheck=\"false\" value=\"").append(escape(start)).append("\">")
					.append("<span id=\"roles\" class=\"roles\">").append(escape(roles(this.users.get(start))))
					.append("</span><button type=\"button\" id=\"open\" class=\"open\" tabindex=\"-1\"")
					.append(" aria-label=\"Show every test user\">&#9662;</button></div>")
					.append("<ul id=\"users\" role=\"listbox\" aria-label=\"Test users\" hidden>");
			int number = 0;
			for (Map.Entry<String, List<String>> user : this.users.entrySet()) {
				String username = escape(user.getKey());
				String roles = escape(roles(user.getValue()));
				form.append("<li role=\"option\" id=\"user-").append(number++).append("\" aria-selected=\"")
						.append(user.getKey().equals(start)).append("\" data-name=\"").append(username)
						.append("\" data-roles=\"").append(roles).append("\"><span>").append(username)
						.append("</span> <span class=\"roles\">").append(roles).append("</span></li>");
			}
			form.append("</ul></div><p id=\"none\" role=\"status\" hidden>No test user matches.</p>")
					.append("<button type=\"submit\" id=\"continue\" class=\"continue\">Continue as ")
					.append(escape(start)).append("</button></form>");
		}
		String html = PAGE.replace("${provider}", escape(provider)).replace("${form}", form);
		send(exchange, 200, "text/html; charset=utf-8", html);
	}

	private static String roles(List<String> roles) {
		return String.join(", ", roles);
	}

	/**
	 * Signs in as the chosen user, returning the browser to the application.
	 */
	private void signIn(HttpExchange exchange) throws IOException {
		Map<String, String> form = readForm(exchange);
		String username = form.get("username");
		String authorizeUrl = form.get("authorize");
		if ((username == null) || !this.users.containsKey(username) || (authorizeUrl == null)) {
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

	static String escape(String text) {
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
