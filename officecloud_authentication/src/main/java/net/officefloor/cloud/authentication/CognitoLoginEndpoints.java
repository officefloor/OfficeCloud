package net.officefloor.cloud.authentication;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.officefloor.server.http.HttpRequest;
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
 * Tokens never leave the server. Signing in starts a session held by
 * {@link CognitoSessions}, and the browser holds only its id, in an
 * <code>HttpOnly</code>, <code>Secure</code>, <code>SameSite=Strict</code>
 * cookie. The front end knows it is signed in when <code>GET me</code> returns
 * <code>200</code>.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLoginEndpoints {

	/**
	 * Reads and writes JSON.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * <code>POST login</code>: signs in with <code>{"username", "password"}</code>
	 * and starts a session.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param sessions       {@link CognitoSessions}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void login(ServerHttpConnection connection, CognitoSessions sessions, CrossSiteCheck crossSiteCheck)
			throws IOException {
		HttpRequest request = connection.getRequest();

		// Refuse sign in from other sites
		if (crossSiteCheck.isCrossSiteChange(request)) {
			sendError(connection, HttpStatus.FORBIDDEN, "Sign in from another site is not allowed");
			return;
		}

		// Read the credentials
		String username;
		String password;
		try (InputStream entity = request.getEntity()) {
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
		CognitoSessions.NewSession session;
		try {
			session = sessions.start(username, password);
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}

		// Replace any previous session, so a session token is never reused
		String previousSessionToken = CognitoSessionHttpSecuritySource.getSessionToken(request);
		if (previousSessionToken != null) {
			sessions.discard(previousSessionToken);
		}

		// Only the session token goes to the browser
		CognitoSessionHttpSecuritySource.setSessionCookie(connection.getResponse(), session.getSessionToken(),
				CognitoSessions.SESSION_DURATION.getSeconds());
		sendUser(connection, session.getUser().getClaims(), session.getUser().getGroups());
	}

	/**
	 * <code>POST logout</code>: ends the session and signs the user out of every
	 * session.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param sessions       {@link CognitoSessions}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void logout(ServerHttpConnection connection, CognitoSessions sessions, CrossSiteCheck crossSiteCheck)
			throws IOException {
		HttpRequest request = connection.getRequest();
		if (crossSiteCheck.isCrossSiteChange(request)) {
			sendError(connection, HttpStatus.FORBIDDEN, "Sign out from another site is not allowed");
			return;
		}
		String sessionToken = CognitoSessionHttpSecuritySource.getSessionToken(request);
		if (sessionToken != null) {
			sessions.end(sessionToken);
		}
		CognitoSessionHttpSecuritySource.setSessionCookie(connection.getResponse(), "", 0);
		connection.getResponse().getHeaders().addHeader("Cache-Control", "no-store");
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
		sendUser(connection, user, user.getGroups());
	}

	/*
	 * ======================= Helpers ===========================
	 */

	private static boolean isBlank(String value) {
		return (value == null) || value.isBlank();
	}

	private static void sendUser(ServerHttpConnection connection, CognitoClaims user, List<String> groups)
			throws IOException {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("subject", user.getSubject());
		body.put("username", user.getUsername());
		body.put("groups", groups);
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
