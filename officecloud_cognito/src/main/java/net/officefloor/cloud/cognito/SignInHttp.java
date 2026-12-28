package net.officefloor.cloud.cognito;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reading and answering the sign in endpoints, shared by the base and every
 * {@link SignInPlugIn}, so each answers the same way.
 *
 * @author Daniel Sagenschneider
 */
public final class SignInHttp {

	/**
	 * Reads and writes JSON.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();
	/**
	 * Completes a sign in: replaces any previous session and sends the user.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @param session    {@link CognitoSessions.NewSession}.
	 * @throws IOException If fails to write the response.
	 */
	public static void signedIn(ServerHttpConnection connection, CognitoSessions sessions,
			CognitoSessions.NewSession session) throws IOException {
		HttpRequest request = connection.getRequest();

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
	 * Sends <code>202</code>, as empty JSON, so the page reads it as it does any
	 * other answer.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the response.
	 */
	public static void sendAccepted(ServerHttpConnection connection) throws IOException {
		sendJson(connection, HttpStatus.ACCEPTED, Map.of());
	}

	/**
	 * Reads the JSON body.
	 *
	 * @param request {@link HttpRequest}.
	 * @return JSON body, or an empty object if none or not JSON.
	 */
	public static JsonNode readJson(HttpRequest request) {
		try (InputStream entity = request.getEntity()) {
			JsonNode body = mapper.readTree(entity);
			return ((body == null) || (!body.isObject())) ? mapper.createObjectNode() : body;
		} catch (Exception ex) {
			return mapper.createObjectNode();
		}
	}

	/**
	 * Obtains the session token of the signed in user.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @return Session token.
	 */
	public static String sessionToken(ServerHttpConnection connection) {
		return CognitoSessionHttpSecuritySource.getSessionToken(connection.getRequest());
	}

	/**
	 * Sends <code>204</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 */
	public static void sendNoContent(ServerHttpConnection connection) {
		connection.getResponse().getHeaders().addHeader("Cache-Control", "no-store");
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

	/**
	 * Indicates whether a value is missing.
	 *
	 * @param value Value.
	 * @return <code>true</code> if <code>null</code> or blank.
	 */
	public static boolean isBlank(String value) {
		return (value == null) || value.isBlank();
	}

	/**
	 * Sends the signed in user, as <code>{"subject", "username", "groups"}</code>,
	 * with their <code>email</code>, <code>emailVerified</code>,
	 * <code>name</code>, <code>givenName</code>, <code>familyName</code> and
	 * <code>phone</code>, each left out when not known.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param user       {@link CognitoClaims}.
	 * @param groups     Groups of the user.
	 * @throws IOException If fails to write the response.
	 */
	public static void sendUser(ServerHttpConnection connection, CognitoClaims user, List<String> groups)
			throws IOException {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("subject", user.getSubject());
		body.put("username", user.getUsername());
		body.put("groups", groups);
		if (user.getEmail() != null) {
			body.put("email", user.getEmail());
			body.put("emailVerified", user.isEmailVerified());
		}
		Map<String, String> known = new LinkedHashMap<>();
		known.put("name", user.getName());
		known.put("givenName", user.getGivenName());
		known.put("familyName", user.getFamilyName());
		known.put("phone", user.getPhone());
		known.forEach((name, value) -> {
			if (value != null) {
				body.put(name, value);
			}
		});
		sendJson(connection, HttpStatus.OK, body);
	}

	/**
	 * Sends an error, as <code>{"error"}</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param status     {@link HttpStatus}.
	 * @param message    Message for the person.
	 * @throws IOException If fails to write the response.
	 */
	public static void sendError(ServerHttpConnection connection, HttpStatus status, String message)
			throws IOException {
		sendJson(connection, status, Map.of("error", message));
	}

	/**
	 * Sends JSON, never cached.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param status     {@link HttpStatus}.
	 * @param body       Body, written as JSON.
	 * @throws IOException If fails to write the response.
	 */
	public static void sendJson(ServerHttpConnection connection, HttpStatus status, Object body)
			throws IOException {
		HttpResponse response = connection.getResponse();
		response.setStatus(status);
		response.setContentType("application/json", StandardCharsets.UTF_8);
		response.getHeaders().addHeader("Cache-Control", "no-store");
		response.getEntityWriter().write(mapper.writeValueAsString(body));
	}


	/**
	 * All access via static methods.
	 */
	private SignInHttp() {
	}

}
