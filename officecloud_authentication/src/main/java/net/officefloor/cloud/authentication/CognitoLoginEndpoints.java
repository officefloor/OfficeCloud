package net.officefloor.cloud.authentication;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import net.officefloor.server.http.HttpHeader;
import net.officefloor.server.http.HttpRequestCookie;
import net.officefloor.server.http.HttpResponse;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.web.security.HttpAccess;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Standard sign in endpoints, so every front end uses the same calls. Added
 * under a base path by {@link CognitoHttpSecurity#addLoginEndpoints}.
 * <p>
 * The refresh token is kept in an <code>HttpOnly</code>, <code>Secure</code>,
 * <code>SameSite=Strict</code> cookie, limited to the base path, so the page's
 * scripts never see it. The access token is returned for the front end to hold
 * in memory and send as <code>Authorization: Bearer &lt;token&gt;</code>.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLoginEndpoints {

	/**
	 * Name of the cookie holding the refresh token.
	 */
	public static final String REFRESH_COOKIE = "officecloud_refresh";

	/**
	 * How long the refresh cookie lasts, in seconds. Matches Cognito's default
	 * refresh token validity of 30 days. Cognito still decides if it is valid.
	 */
	public static final long REFRESH_COOKIE_MAX_AGE = 30L * 24 * 60 * 60;

	/**
	 * Reads and writes JSON.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * <code>POST login</code>: signs in with <code>{"username", "password"}</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param login      {@link CognitoLogin}.
	 * @throws IOException If fails to write the response.
	 */
	public void login(ServerHttpConnection connection, CognitoLogin login) throws IOException {

		// Read the credentials
		String username;
		String password;
		try (InputStream entity = connection.getRequest().getEntity()) {
			JsonNode body = mapper.readTree(entity);
			username = (body == null) ? null : body.path("username").asString(null);
			password = (body == null) ? null : body.path("password").asString(null);
		} catch (Exception ex) {
			username = null;
			password = null;
		}
		if (isBlank(username) || isBlank(password)) {
			sendError(connection, HttpStatus.BAD_REQUEST, "Provide username and password");
			return;
		}

		// Sign in
		LoginTokens tokens;
		try {
			tokens = login.login(username, password);
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}

		// Keep the refresh token out of reach of scripts
		setRefreshCookie(connection, tokens.getRefreshToken(), REFRESH_COOKIE_MAX_AGE);
		sendTokens(connection, tokens);
	}

	/**
	 * <code>POST refresh</code>: obtains new tokens with the refresh cookie.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param login      {@link CognitoLogin}.
	 * @throws IOException If fails to write the response.
	 */
	public void refresh(ServerHttpConnection connection, CognitoLogin login) throws IOException {
		HttpRequestCookie cookie = connection.getRequest().getCookies().getCookie(REFRESH_COOKIE);
		if ((cookie == null) || isBlank(cookie.getValue())) {
			sendError(connection, HttpStatus.UNAUTHORIZED, "Not signed in");
			return;
		}
		LoginTokens tokens;
		try {
			tokens = login.refresh(cookie.getValue());
		} catch (LoginFailedException ex) {
			setRefreshCookie(connection, "", 0);
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}
		sendTokens(connection, tokens);
	}

	/**
	 * <code>POST logout</code>: signs the user out of every session.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param login      {@link CognitoLogin}.
	 */
	@HttpAccess
	public void logout(ServerHttpConnection connection, CognitoLogin login) {
		HttpHeader authorization = connection.getRequest().getHeaders().getHeader("Authorization");
		String value = (authorization == null) ? "" : authorization.getValue();
		if (value.regionMatches(true, 0, "Bearer ", 0, "Bearer ".length())) {
			try {
				login.logout(value.substring("Bearer ".length()).trim());
			} catch (LoginFailedException ex) {
				// Already signed out, so carry on to clear the cookie
			}
		}
		setRefreshCookie(connection, "", 0);
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

	/**
	 * <code>GET me</code>: the signed in user.
	 *
	 * @param user       {@link CognitoClaims}.
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the response.
	 */
	@HttpAccess
	public void me(CognitoClaims user, ServerHttpConnection connection) throws IOException {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("subject", user.getSubject());
		body.put("username", user.getUsername());
		body.put("groups", user.getGroups());
		sendJson(connection, HttpStatus.OK, body);
	}

	/*
	 * ======================= Helpers ===========================
	 */

	private static boolean isBlank(String value) {
		return (value == null) || value.isBlank();
	}

	/**
	 * Sets the refresh cookie, limited to the base path of the endpoints.
	 */
	private static void setRefreshCookie(ServerHttpConnection connection, String value, long maxAge) {
		String path = basePath(connection.getRequest().getUri());
		connection.getResponse().getCookies().setCookie(REFRESH_COOKIE, value, (cookie) -> cookie.setHttpOnly(true)
				.setSecure(true).setPath(path).setMaxAge(maxAge).addExtension("SameSite=Strict"));
	}

	/**
	 * Obtains the base path from the request path, such as <code>/auth</code>
	 * from <code>/auth/login</code>.
	 */
	static String basePath(String uri) {
		int query = uri.indexOf('?');
		String path = (query >= 0) ? uri.substring(0, query) : uri;
		int last = path.lastIndexOf('/');
		return (last <= 0) ? "/" : path.substring(0, last);
	}

	private static void sendTokens(ServerHttpConnection connection, LoginTokens tokens) throws IOException {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("accessToken", tokens.getAccessToken());
		body.put("idToken", tokens.getIdToken());
		body.put("expiresIn", tokens.getExpiresInSeconds());
		sendJson(connection, HttpStatus.OK, body);
	}

	private static void sendError(ServerHttpConnection connection, HttpStatus status, String message)
			throws IOException {
		sendJson(connection, status, Map.of("error", message));
	}

	private static void sendJson(ServerHttpConnection connection, HttpStatus status, Object body)
			throws IOException {
		HttpResponse response = connection.getResponse();
		response.setStatus(status);
		response.setContentType("application/json", StandardCharsets.UTF_8);
		response.getHeaders().addHeader("Cache-Control", "no-store");
		response.getEntityWriter().write(mapper.writeValueAsString(body));
	}

}
