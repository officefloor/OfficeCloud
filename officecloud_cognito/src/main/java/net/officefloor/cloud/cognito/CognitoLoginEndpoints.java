package net.officefloor.cloud.cognito;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import net.officefloor.server.http.HttpRequest;
import net.officefloor.server.http.HttpRequestCookie;
import net.officefloor.server.http.HttpResponse;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.web.HttpPathParameter;
import net.officefloor.web.security.HttpAccess;
import net.officefloor.web.security.HttpAccessControl;

/**
 * <p>
 * Sign in endpoints every way of signing in shares: the person signed in,
 * signing out, signing in through a third party, such as Google, and an
 * administrator removing a person's account. Added
 * under a base path by {@link CognitoHttpSecurity#addLoginEndpoints}, beside
 * those of each {@link SignInPlugIn}.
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
			SignInHttp.sendError(connection, HttpStatus.FORBIDDEN, "Sign out from another site is not allowed");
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
	 * <p>
	 * <code>GET login/{provider}</code>: starts signing in through a third party
	 * provider, such as <code>login/google</code>, by sending the browser to
	 * Cognito.
	 * <p>
	 * The optional <code>return</code> query parameter is the path in the
	 * application to return to once signed in. Only paths on this site are used.
	 *
	 * @param provider   Identifier of the provider.
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @throws IOException If fails to write the response.
	 */
	public void signIn(@HttpPathParameter("provider") String provider, ServerHttpConnection connection,
			CognitoSessions sessions) throws IOException {
		Map<String, String> query = queryParameters(connection.getRequest());
		Optional<CognitoSessions.SignInStart> start = sessions.beginSignIn(provider, query.get("return"));
		if (start.isEmpty()) {
			SignInHttp.sendError(connection, HttpStatus.NOT_FOUND, "No such sign in provider");
			return;
		}

		// Remember the sign in while the browser is away, then send it to Cognito
		HttpResponse response = connection.getResponse();
		setSignInCookie(response, start.get().getFlowCookie(), CognitoSessions.SIGN_IN_DURATION.getSeconds());
		response.setStatus(HttpStatus.SEE_OTHER);
		response.getHeaders().addHeader("Location", start.get().getAuthorizeUrl());
		response.getHeaders().addHeader("Cache-Control", "no-store");
		response.getHeaders().addHeader("Referrer-Policy", "no-referrer");
	}

	/**
	 * <p>
	 * <code>GET callback</code>: Cognito returns the browser here after signing
	 * in through a third party provider. Exchanges the code for tokens and starts
	 * a session.
	 * <p>
	 * Answers with a page that moves the browser on to the return path, adding
	 * <code>signin=failed</code> if signing in failed. A page is used rather than
	 * a redirect, so the browser sends the new <code>SameSite=Strict</code>
	 * session cookie on its next request: a redirect would still count as coming
	 * from the provider's site.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @throws IOException If fails to write the response.
	 */
	public void callback(ServerHttpConnection connection, CognitoSessions sessions) throws IOException {
		HttpRequest request = connection.getRequest();
		HttpResponse response = connection.getResponse();

		// The sign in is used once only
		HttpRequestCookie flowCookie = request.getCookies().getCookie(CognitoSessions.SIGN_IN_COOKIE);
		setSignInCookie(response, "", 0);
		Optional<CognitoSessions.SignInFlow> flow = sessions
				.openSignIn(flowCookie == null ? null : flowCookie.getValue());
		if (flow.isEmpty()) {
			sendContinue(connection, "/", false);
			return;
		}
		String returnPath = flow.get().getReturnPath();

		// Refused or cancelled at the provider
		Map<String, String> query = queryParameters(request);
		if (query.containsKey("error")) {
			sendContinue(connection, returnPath, false);
			return;
		}

		// Sign in
		CognitoSessions.NewSession session;
		try {
			session = sessions.completeSignIn(flow.get(), query.get("state"), query.get("code"));
		} catch (LoginFailedException ex) {
			sendContinue(connection, returnPath, false);
			return;
		}

		// Replace any previous session, so a session token is never reused
		String previousSessionToken = CognitoSessionHttpSecuritySource.getSessionToken(request);
		if (previousSessionToken != null) {
			sessions.discard(previousSessionToken);
		}
		CognitoSessionHttpSecuritySource.setSessionCookie(response, session.getSessionToken(),
				CognitoSessions.SESSION_DURATION.getSeconds());
		sendContinue(connection, returnPath, true);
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
		SignInHttp.sendUser(connection, user, user.getGroups());
	}

	/**
	 * <code>DELETE users/{username}</code>: removes a person's account, and ends
	 * their sessions on every device. The signed in user must have the
	 * administrator role, <code>admin</code> unless configured otherwise. Answers
	 * <code>204</code>, <code>401</code> if not signed in, <code>403</code>
	 * without the role, <code>404</code> if there is no such account, or
	 * <code>409</code> if it is their own.
	 *
	 * @param username   User name.
	 * @param caller     {@link HttpAccessControl} of the signed in user.
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @throws IOException If fails to write the response.
	 */
	public void removeUser(@HttpPathParameter("username") String username, HttpAccessControl caller,
			ServerHttpConnection connection, CognitoSessions sessions) throws IOException {
		CognitoSessions.Removal removal;
		try {
			removal = sessions.removePerson(caller, username);
		} catch (NotPermittedException ex) {
			SignInHttp.sendError(connection, HttpStatus.FORBIDDEN, "Not permitted");
			return;
		}
		switch (removal) {
		case REMOVED -> SignInHttp.sendNoContent(connection);
		case NOT_FOUND -> SignInHttp.sendError(connection, HttpStatus.NOT_FOUND, "No such account");
		case YOURSELF -> SignInHttp.sendError(connection, HttpStatus.CONFLICT, "You can not remove your own account");
		}
	}

	/*
	 * ======================= Helpers ===========================
	 */

	/**
	 * Sets the cookie holding a sign in through a third party provider. It is
	 * <code>SameSite=Lax</code>, so the browser sends it on returning from the
	 * provider's site.
	 *
	 * @param response   {@link HttpResponse}.
	 * @param flowCookie Value. Empty with a zero age to clear the cookie.
	 * @param maxAge     Age of the cookie in seconds.
	 */
	private static void setSignInCookie(HttpResponse response, String flowCookie, long maxAge) {
		response.getCookies().setCookie(CognitoSessions.SIGN_IN_COOKIE, flowCookie, (cookie) -> cookie
				.setHttpOnly(true).setSecure(true).setPath("/").setMaxAge(maxAge).addExtension("SameSite=Lax"));
	}

	/**
	 * Reads the query parameters.
	 *
	 * @param request {@link HttpRequest}.
	 * @return Query parameters. The first value of each.
	 */
	private static Map<String, String> queryParameters(HttpRequest request) {
		Map<String, String> parameters = new HashMap<>();
		String uri = request.getUri();
		int queryStart = uri.indexOf('?');
		if (queryStart < 0) {
			return parameters;
		}
		String query = uri.substring(queryStart + 1);
		int fragment = query.indexOf('#');
		if (fragment >= 0) {
			query = query.substring(0, fragment);
		}
		for (String pair : query.split("&")) {
			if (pair.isEmpty()) {
				continue;
			}
			int equals = pair.indexOf('=');
			try {
				String name = URLDecoder.decode(equals < 0 ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
				String value = equals < 0 ? "" : URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
				parameters.putIfAbsent(name, value);
			} catch (IllegalArgumentException ex) {
				// Ignore badly encoded parameter
			}
		}
		return parameters;
	}

	/**
	 * Sends a page that moves the browser on to the path in the application.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param returnPath Path in the application, already checked to be on this
	 *                   site.
	 * @param isSignedIn Whether signed in.
	 * @throws IOException If fails to write the response.
	 */
	private static void sendContinue(ServerHttpConnection connection, String returnPath, boolean isSignedIn)
			throws IOException {
		String path = CognitoSessions.safeReturnPath(returnPath);
		if (!isSignedIn) {
			path = path + (path.contains("?") ? "&" : "?") + "signin=failed";
		}
		String escaped = path.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">",
				"&gt;");
		HttpResponse response = connection.getResponse();
		response.setStatus(HttpStatus.OK);
		response.setContentType("text/html", StandardCharsets.UTF_8);
		response.getHeaders().addHeader("Cache-Control", "no-store");
		response.getHeaders().addHeader("Referrer-Policy", "no-referrer");
		response.getHeaders().addHeader("Content-Security-Policy", "default-src 'none'");
		response.getEntityWriter()
				.write("<!doctype html><html><head><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"0;url="
						+ escaped + "\"><title>Signing in</title></head><body><a href=\"" + escaped
						+ "\">Continue</a></body></html>");
	}


}
