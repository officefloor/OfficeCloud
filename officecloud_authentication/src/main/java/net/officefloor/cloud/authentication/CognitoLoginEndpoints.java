package net.officefloor.cloud.authentication;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.authentication.captcha.Captcha;
import net.officefloor.server.http.HttpRequest;
import net.officefloor.server.http.HttpRequestCookie;
import net.officefloor.server.http.HttpResponse;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.web.HttpPathParameter;
import net.officefloor.web.security.HttpAccess;
import net.officefloor.web.security.HttpAccessControl;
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
	 * Message when the CAPTCHA is not solved.
	 */
	public static final String CAPTCHA_FAILED = "Please complete the check that you are a person";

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
		JsonNode body = readJson(request);
		String username = body.path("username").asString(null);
		String password = body.path("password").asString(null);
		if (isBlank(username) || isBlank(password)) {
			sendError(connection, HttpStatus.BAD_REQUEST, "Provide username and password");
			return;
		}

		// Sign in
		CognitoSessions.Started started;
		try {
			started = sessions.begin(username, password);
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}

		started(connection, sessions, started);
	}

	/**
	 * Answers a step of signing in: signed in, or <code>202</code> with the
	 * further step, <code>{"challenge": "MFA"}</code> for
	 * <code>POST login/mfa</code> or <code>{"challenge": "NEW_PASSWORD"}</code>
	 * for <code>POST login/password</code>.
	 */
	private static void started(ServerHttpConnection connection, CognitoSessions sessions,
			CognitoSessions.Started started) throws IOException {
		if (started.getChallenge() != null) {
			setChallengeCookie(connection.getResponse(), started.getChallengeCookie(),
					CognitoSessions.CHALLENGE_DURATION.getSeconds());
			sendJson(connection, HttpStatus.ACCEPTED, Map.of("challenge", started.getChallenge().name()));
			return;
		}
		setChallengeCookie(connection.getResponse(), "", 0);
		signedIn(connection, sessions, started.getSession());
	}

	/**
	 * <code>POST login/mfa</code>: finishes signing in with
	 * <code>{"code"}</code> from the user's authenticator app, after
	 * <code>POST login</code> answered <code>202</code>. A wrong code may be
	 * tried again while the sign in lasts.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param sessions       {@link CognitoSessions}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void loginMfa(ServerHttpConnection connection, CognitoSessions sessions, CrossSiteCheck crossSiteCheck)
			throws IOException {
		HttpRequest request = connection.getRequest();
		if (crossSiteCheck.isCrossSiteChange(request)) {
			sendError(connection, HttpStatus.FORBIDDEN, "Sign in from another site is not allowed");
			return;
		}
		String code = readJson(request).path("code").asString(null);
		CognitoSessions.NewSession session;
		try {
			session = sessions.completeMfa(challengeCookie(request), code);
		} catch (MfaCodeException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage()); // may try again
			return;
		} catch (LoginFailedException ex) {
			setChallengeCookie(connection.getResponse(), "", 0);
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}
		setChallengeCookie(connection.getResponse(), "", 0);
		signedIn(connection, sessions, session);
	}

	/**
	 * <code>POST login/password</code>: sets the user's own password with
	 * <code>{"password"}</code>, on first signing in after an invitation, after
	 * <code>POST login</code> answered <code>202</code>
	 * <code>{"challenge": "NEW_PASSWORD"}</code>. A password that is not
	 * acceptable answers <code>400</code> and may be tried again.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param sessions       {@link CognitoSessions}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void loginPassword(ServerHttpConnection connection, CognitoSessions sessions,
			CrossSiteCheck crossSiteCheck) throws IOException {
		HttpRequest request = connection.getRequest();
		if (crossSiteCheck.isCrossSiteChange(request)) {
			sendError(connection, HttpStatus.FORBIDDEN, "Sign in from another site is not allowed");
			return;
		}
		String password = readJson(request).path("password").asString(null);
		CognitoSessions.Started started;
		try {
			started = sessions.completeNewPassword(challengeCookie(request), password);
		} catch (PasswordException ex) {
			sendError(connection, HttpStatus.BAD_REQUEST, ex.getMessage()); // may try again
			return;
		} catch (LoginFailedException ex) {
			setChallengeCookie(connection.getResponse(), "", 0);
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}
		started(connection, sessions, started);
	}

	/**
	 * <code>POST signup</code>: signs a new user up with
	 * <code>{"username", "password", "email", "captcha"}</code>, where
	 * <code>captcha</code> is the solution to the challenge from
	 * <code>GET captcha</code>. Cognito emails a code to confirm the email. Answers <code>202</code> with
	 * <code>{"codeSentTo"}</code>, the masked email. Only when sign up is turned
	 * on, otherwise <code>404</code>.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param login          {@link CognitoLogin}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void signUp(ServerHttpConnection connection, CognitoLogin login, CrossSiteCheck crossSiteCheck,
			Captcha captcha) throws IOException {
		if (!checkSignUp(connection, login, crossSiteCheck)) {
			return;
		}
		JsonNode body = readJson(connection.getRequest());

		// A person, not a script, must be signing up
		if (!captcha.verify(body.path("captcha").asString(null))) {
			sendError(connection, HttpStatus.BAD_REQUEST, CAPTCHA_FAILED);
			return;
		}

		String username = body.path("username").asString(null);
		String password = body.path("password").asString(null);
		String email = body.path("email").asString(null);
		if (isBlank(username) || isBlank(password) || isBlank(email)) {
			sendError(connection, HttpStatus.BAD_REQUEST, "Provide username, password and email");
			return;
		}
		String codeSentTo;
		try {
			codeSentTo = login.signUp(username, password, email);
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.BAD_REQUEST, ex.getMessage());
			return;
		}
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("codeSentTo", codeSentTo);
		sendJson(connection, HttpStatus.ACCEPTED, answer);
	}

	/**
	 * <code>POST signup/confirm</code>: confirms a sign up with
	 * <code>{"username", "code"}</code>, the code emailed. Answers
	 * <code>204</code>, then the user signs in.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param login          {@link CognitoLogin}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void signUpConfirm(ServerHttpConnection connection, CognitoLogin login, CrossSiteCheck crossSiteCheck)
			throws IOException {
		if (!checkSignUp(connection, login, crossSiteCheck)) {
			return;
		}
		JsonNode body = readJson(connection.getRequest());
		String username = body.path("username").asString(null);
		String code = body.path("code").asString(null);
		if (isBlank(username) || isBlank(code)) {
			sendError(connection, HttpStatus.BAD_REQUEST, "Provide username and code");
			return;
		}
		try {
			login.confirmSignUp(username, code);
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.BAD_REQUEST, ex.getMessage());
			return;
		}
		sendNoContent(connection);
	}

	/**
	 * <code>POST signup/resend</code>: emails a new sign up code, for
	 * <code>{"username"}</code>. Always answers <code>202</code>.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param login          {@link CognitoLogin}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void signUpResend(ServerHttpConnection connection, CognitoLogin login, CrossSiteCheck crossSiteCheck)
			throws IOException {
		if (!checkSignUp(connection, login, crossSiteCheck)) {
			return;
		}
		String username = readJson(connection.getRequest()).path("username").asString(null);
		if (!isBlank(username)) {
			login.resendSignUpCode(username);
		}
		sendAccepted(connection);
	}

	/**
	 * <code>POST password/forgot</code>: emails a code to reset the password,
	 * for <code>{"username"}</code>, a user name or verified email. Always
	 * answers <code>202</code>, so it does not reveal who has an account.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param login          {@link CognitoLogin}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void passwordForgot(ServerHttpConnection connection, CognitoLogin login, CrossSiteCheck crossSiteCheck)
			throws IOException {
		if (crossSiteCheck.isCrossSiteChange(connection.getRequest())) {
			sendError(connection, HttpStatus.FORBIDDEN, "Not allowed from another site");
			return;
		}
		String username = readJson(connection.getRequest()).path("username").asString(null);
		if (!isBlank(username)) {
			login.forgotPassword(username);
		}
		sendAccepted(connection);
	}

	/**
	 * <code>POST password/reset</code>: sets a new password with
	 * <code>{"username", "code", "password"}</code>, the code emailed by
	 * <code>POST password/forgot</code>. Answers <code>204</code>, or
	 * <code>400</code>.
	 *
	 * @param connection     {@link ServerHttpConnection}.
	 * @param login          {@link CognitoLogin}.
	 * @param crossSiteCheck {@link CrossSiteCheck}.
	 * @throws IOException If fails to write the response.
	 */
	public void passwordReset(ServerHttpConnection connection, CognitoLogin login, CrossSiteCheck crossSiteCheck)
			throws IOException {
		if (crossSiteCheck.isCrossSiteChange(connection.getRequest())) {
			sendError(connection, HttpStatus.FORBIDDEN, "Not allowed from another site");
			return;
		}
		JsonNode body = readJson(connection.getRequest());
		String username = body.path("username").asString(null);
		String code = body.path("code").asString(null);
		String password = body.path("password").asString(null);
		if (isBlank(username) || isBlank(code) || isBlank(password)) {
			sendError(connection, HttpStatus.BAD_REQUEST, "Provide username, code and password");
			return;
		}
		try {
			login.confirmForgotPassword(username, code, password);
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.BAD_REQUEST, ex.getMessage());
			return;
		}
		sendNoContent(connection);
	}

	/**
	 * <code>POST password/change</code>: changes the signed in user's password
	 * with <code>{"password", "newPassword"}</code>. Answers <code>204</code>,
	 * <code>400</code> for a new password that is not acceptable, or
	 * <code>401</code> for a wrong current password.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @throws IOException If fails to write the response.
	 */
	@HttpAccess
	public void passwordChange(ServerHttpConnection connection, CognitoSessions sessions) throws IOException {
		JsonNode body = readJson(connection.getRequest());
		String password = body.path("password").asString(null);
		String newPassword = body.path("newPassword").asString(null);
		if (isBlank(password) || isBlank(newPassword)) {
			sendError(connection, HttpStatus.BAD_REQUEST, "Provide password and newPassword");
			return;
		}
		try {
			sessions.changePassword(sessionToken(connection), password, newPassword);
		} catch (PasswordException ex) {
			sendError(connection, HttpStatus.BAD_REQUEST, ex.getMessage());
			return;
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}
		sendNoContent(connection);
	}

	/**
	 * <code>GET captcha</code>: the challenge to solve before signing up, as
	 * ALTCHA's challenge JSON. Only when sign up is turned on, otherwise
	 * <code>404</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param login      {@link CognitoLogin}.
	 * @param captcha    {@link Captcha}.
	 * @throws IOException If fails to write the response.
	 */
	public void captcha(ServerHttpConnection connection, CognitoLogin login, Captcha captcha) throws IOException {
		if (!login.isSignUpEnabled()) {
			sendError(connection, HttpStatus.NOT_FOUND, "Sign up is not available");
			return;
		}
		HttpResponse response = connection.getResponse();
		response.setStatus(HttpStatus.OK);
		response.setContentType("application/json", StandardCharsets.UTF_8);
		response.getHeaders().addHeader("Cache-Control", "no-store");
		response.getEntityWriter().write(captcha.createChallenge());
	}

	/**
	 * <code>POST users</code>: invites a user, with
	 * <code>{"username", "email"}</code>. The signed in user must have the
	 * administrator role, <code>admin</code> unless configured otherwise.
	 * Cognito emails the new user a temporary password. Answers
	 * <code>201</code>, <code>400</code> if refused, <code>401</code> if not
	 * signed in, or <code>403</code> without the role.
	 *
	 * @param caller         {@link HttpAccessControl} of the signed in user.
	 * @param connection     {@link ServerHttpConnection}.
	 * @param login          {@link CognitoLogin}.
	 * @throws IOException If fails to write the response.
	 */
	public void inviteUser(HttpAccessControl caller, ServerHttpConnection connection, CognitoLogin login)
			throws IOException {
		JsonNode body = readJson(connection.getRequest());
		String username = body.path("username").asString(null);
		String email = body.path("email").asString(null);
		try {
			if (!caller.inRole(login.getAdminRole())) {
				throw new NotPermittedException(login.getAdminRole());
			}
			if (isBlank(username) || isBlank(email)) {
				sendError(connection, HttpStatus.BAD_REQUEST, "Provide username and email");
				return;
			}
			login.invite(caller, username, email);
		} catch (NotPermittedException ex) {
			sendError(connection, HttpStatus.FORBIDDEN, "Not permitted");
			return;
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.BAD_REQUEST, ex.getMessage());
			return;
		}
		connection.getResponse().getHeaders().addHeader("Cache-Control", "no-store");
		connection.getResponse().setStatus(HttpStatus.CREATED);
	}

	/**
	 * Checks a sign up request may go ahead.
	 */
	private static boolean checkSignUp(ServerHttpConnection connection, CognitoLogin login,
			CrossSiteCheck crossSiteCheck) throws IOException {
		if (!login.isSignUpEnabled()) {
			sendError(connection, HttpStatus.NOT_FOUND, "Sign up is not available");
			return false;
		}
		if (crossSiteCheck.isCrossSiteChange(connection.getRequest())) {
			sendError(connection, HttpStatus.FORBIDDEN, "Not allowed from another site");
			return false;
		}
		return true;
	}

	/**
	 * Obtains the value of the waiting sign in cookie.
	 */
	private static String challengeCookie(HttpRequest request) {
		HttpRequestCookie cookie = request.getCookies().getCookie(CognitoSessions.CHALLENGE_COOKIE);
		return (cookie == null) ? null : cookie.getValue();
	}

	/**
	 * Completes a sign in: replaces any previous session and sends the user.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @param session    {@link CognitoSessions.NewSession}.
	 * @throws IOException If fails to write the response.
	 */
	private static void signedIn(ServerHttpConnection connection, CognitoSessions sessions,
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
			sendError(connection, HttpStatus.NOT_FOUND, "No such sign in provider");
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
	 * <code>GET mfa</code>: whether the signed in user is asked for an
	 * authenticator code, as <code>{"enabled"}</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @throws IOException If fails to write the response.
	 */
	@HttpAccess
	public void mfa(ServerHttpConnection connection, CognitoSessions sessions) throws IOException {
		try {
			boolean isEnabled = sessions.isMfaEnabled(sessionToken(connection));
			sendJson(connection, HttpStatus.OK, Map.of("enabled", isEnabled));
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
		}
	}

	/**
	 * <code>POST mfa/setup</code>: starts setting up an authenticator app.
	 * Answers <code>{"secret", "uri"}</code>: the secret to type in, and the
	 * <code>otpauth://</code> address to show as a QR code. Finish with
	 * <code>POST mfa/confirm</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @throws IOException If fails to write the response.
	 */
	@HttpAccess
	public void mfaSetup(ServerHttpConnection connection, CognitoSessions sessions) throws IOException {
		try {
			CognitoSessions.MfaSetup setup = sessions.setUpMfa(sessionToken(connection));
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("secret", setup.getSecret());
			body.put("uri", setup.getUri());
			sendJson(connection, HttpStatus.OK, body);
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
		}
	}

	/**
	 * <code>POST mfa/confirm</code>: finishes setting up an authenticator app
	 * with <code>{"code"}</code> it shows. From then on its code is asked for at
	 * sign in. Answers <code>204</code>, or <code>400</code> for a wrong code.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @throws IOException If fails to write the response.
	 */
	@HttpAccess
	public void mfaConfirm(ServerHttpConnection connection, CognitoSessions sessions) throws IOException {
		String code = readJson(connection.getRequest()).path("code").asString(null);
		try {
			sessions.confirmMfa(sessionToken(connection), code);
		} catch (MfaCodeException ex) {
			sendError(connection, HttpStatus.BAD_REQUEST, ex.getMessage());
			return;
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}
		sendNoContent(connection);
	}

	/**
	 * <code>POST mfa/disable</code>: stops asking for an authenticator code, with
	 * <code>{"password", "code"}</code>. Both are needed, so an open session
	 * alone cannot turn it off. Answers <code>204</code>, or <code>401</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @param sessions   {@link CognitoSessions}.
	 * @throws IOException If fails to write the response.
	 */
	@HttpAccess
	public void mfaDisable(ServerHttpConnection connection, CognitoSessions sessions) throws IOException {
		JsonNode body = readJson(connection.getRequest());
		String password = body.path("password").asString(null);
		if (isBlank(password)) {
			sendError(connection, HttpStatus.BAD_REQUEST, "Provide password and code");
			return;
		}
		try {
			sessions.disableMfa(sessionToken(connection), password, body.path("code").asString(null));
		} catch (LoginFailedException ex) {
			sendError(connection, HttpStatus.UNAUTHORIZED, ex.getMessage());
			return;
		}
		sendNoContent(connection);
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

	/**
	 * Sets the cookie holding a sign in waiting for a further step.
	 *
	 * @param response        {@link HttpResponse}.
	 * @param challengeCookie Value. Empty with a zero age to clear the cookie.
	 * @param maxAge          Age of the cookie in seconds.
	 */
	private static void setChallengeCookie(HttpResponse response, String challengeCookie, long maxAge) {
		response.getCookies().setCookie(CognitoSessions.CHALLENGE_COOKIE, challengeCookie,
				(cookie) -> cookie.setHttpOnly(true).setSecure(true).setPath("/").setMaxAge(maxAge)
						.addExtension("SameSite=Strict"));
	}

	/**
	 * Sends <code>202</code>.
	 */
	private static void sendAccepted(ServerHttpConnection connection) {
		connection.getResponse().getHeaders().addHeader("Cache-Control", "no-store");
		connection.getResponse().setStatus(HttpStatus.ACCEPTED);
	}

	/**
	 * Reads the JSON body.
	 *
	 * @param request {@link HttpRequest}.
	 * @return JSON body, or an empty object if none or not JSON.
	 */
	private static JsonNode readJson(HttpRequest request) {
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
	private static String sessionToken(ServerHttpConnection connection) {
		return CognitoSessionHttpSecuritySource.getSessionToken(connection.getRequest());
	}

	/**
	 * Sends <code>204</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 */
	private static void sendNoContent(ServerHttpConnection connection) {
		connection.getResponse().getHeaders().addHeader("Cache-Control", "no-store");
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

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
