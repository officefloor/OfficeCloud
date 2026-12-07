package net.officefloor.cloud.authentication;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.authentication.provider.SignInProvider;
import net.officefloor.cloud.store.KeyValueStore;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Sign in sessions held on the server, so the browser never sees a token.
 * <p>
 * The browser holds only the session token, in a cookie. It is two random
 * values: <code>&lt;session id&gt;.&lt;session secret&gt;</code>. The tokens
 * are kept in a {@link KeyValueStore}, under the session id. They are
 * encrypted by the {@link SessionCipher} with a key derived from both the
 * secret key and the session secret, which is never stored on the server. So
 * the stored tokens can only be read with the store, the secret key and the
 * browser's cookie together. Expired access tokens are refreshed here, with
 * the app client secret.
 * <p>
 * The access token is not checked against Cognito's signing keys. It is
 * received directly from Cognito over TLS and kept on the server, which OpenID
 * Connect allows in place of checking the signature. Its issuer, use and client
 * are still checked.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoSessions {

	/**
	 * <p>
	 * Name of the cookie holding the session token.
	 * <p>
	 * The <code>__Host-</code> prefix makes the browser accept the cookie only
	 * when it is <code>Secure</code>, has <code>Path=/</code> and no
	 * <code>Domain</code>, and comes from this exact host. So another site on a
	 * sibling subdomain cannot set or replace it.
	 */
	public static final String SESSION_COOKIE = "__Host-officecloud_session";

	/**
	 * How long a session lasts. Matches Cognito's default refresh token validity
	 * of 30 days. Cognito still decides if the refresh token is valid.
	 */
	public static final Duration SESSION_DURATION = Duration.ofDays(30);

	/**
	 * How long before the access token expires that it is refreshed, allowing for
	 * clock differences.
	 */
	public static final Duration REFRESH_BEFORE_EXPIRY = Duration.ofSeconds(60);

	/**
	 * Default time a session may go unused before it ends.
	 */
	public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofDays(7);

	/**
	 * Least time between recording that a session was used. Recording on every
	 * request would cost a write each time, beyond the free write allowance.
	 */
	public static final Duration LAST_USED_INTERVAL = Duration.ofHours(1);

	/**
	 * Name of the cookie holding a sign in through a third party provider, while
	 * the browser is away at the provider. <code>SameSite=Lax</code>, as the
	 * browser returns from another site.
	 */
	public static final String SIGN_IN_COOKIE = "__Host-officecloud_signin";

	/**
	 * Time allowed to sign in at a third party provider.
	 */
	public static final Duration SIGN_IN_DURATION = Duration.ofMinutes(10);

	/**
	 * Binds the encrypted sign in to its purpose, so it can never be read as a
	 * session value.
	 */
	private static final String SIGN_IN_BINDING = "officecloud.signin";

	/**
	 * Name of the cookie holding a sign in waiting for a further step: the
	 * authenticator code, or a new password after an invitation.
	 * <code>SameSite=Strict</code>, as the step is answered on this site.
	 */
	public static final String CHALLENGE_COOKIE = "__Host-officecloud_challenge";

	/**
	 * Time allowed to answer the further step, which is as long as Cognito keeps
	 * the sign in open.
	 */
	public static final Duration CHALLENGE_DURATION = Duration
			.ofMinutes(CognitoUserPoolSettings.AUTH_SESSION_MINUTES);

	/**
	 * Binds the encrypted waiting sign in to its purpose.
	 */
	private static final String CHALLENGE_BINDING = "officecloud.challenge";

	/**
	 * Names of the session values.
	 */
	static final String ACCESS_TOKEN = "accessToken", REFRESH_TOKEN = "refreshToken",
			SESSION_EXPIRES_AT = "sessionExpiresAt", LAST_USED_AT = "lastUsedAt";

	/**
	 * Values encrypted when stored. All are encrypted, as encryption also detects
	 * any change, so nothing that decides access can be changed in the store.
	 */
	static final String[] ENCRYPTED = { ACCESS_TOKEN, REFRESH_TOKEN, SESSION_EXPIRES_AT, LAST_USED_AT };

	/*
	 * The ID token is not kept. Every check uses the access token, and leaving the
	 * ID token out keeps a session within 4 KB, so a strongly consistent read of
	 * it costs one DynamoDB read unit rather than two.
	 */

	/**
	 * Generates session ids.
	 */
	private static final SecureRandom random = new SecureRandom();

	/**
	 * Reads the access token claims.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Separates the session id from the session secret in the session token.
	 */
	private static final char TOKEN_SEPARATOR = '.';

	/**
	 * Parts of a session token.
	 */
	private static class SessionToken {

		private final String storeKey;

		private final String sessionSecret;

		private SessionToken(String storeKey, String sessionSecret) {
			this.storeKey = storeKey;
			this.sessionSecret = sessionSecret;
		}
	}

	/**
	 * Reads the session token.
	 *
	 * @param sessionToken Session token from the cookie.
	 * @return {@link SessionToken}, or <code>null</code> if not valid.
	 */
	private static SessionToken parseSessionToken(String sessionToken) {
		if (sessionToken == null) {
			return null;
		}
		int separator = sessionToken.indexOf(TOKEN_SEPARATOR);
		if ((separator <= 0) || (separator == sessionToken.length() - 1)
				|| (sessionToken.indexOf(TOKEN_SEPARATOR, separator + 1) >= 0)) {
			return null;
		}
		String sessionId = sessionToken.substring(0, separator);
		String sessionSecret = sessionToken.substring(separator + 1);
		return new SessionToken(sessionId, sessionSecret);
	}

	/**
	 * Obtains the key in the {@link KeyValueStore} for the session token. It is
	 * the session id only, so the session secret is never stored.
	 *
	 * @param sessionToken Session token from the cookie.
	 * @return Key in the {@link KeyValueStore}, or <code>null</code> if not a
	 *         valid session token.
	 */
	public static String getStoreKey(String sessionToken) {
		SessionToken token = parseSessionToken(sessionToken);
		return (token == null) ? null : token.storeKey;
	}

	/**
	 * Creates a random value.
	 *
	 * @return Random value, Base64 encoded.
	 */
	private static String randomValue() {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	/**
	 * Reads the claims from an access token received directly from Cognito.
	 *
	 * @param accessToken Access token.
	 * @return {@link CognitoClaims}.
	 * @throws IllegalArgumentException If not a readable token.
	 */
	static CognitoClaims readClaims(String accessToken) throws IllegalArgumentException {
		String[] parts = (accessToken == null) ? new String[0] : accessToken.split("\\.");
		if (parts.length != 3) {
			throw new IllegalArgumentException("Not a token");
		}
		try {
			return mapper.readValue(Base64.getUrlDecoder().decode(parts[1]), CognitoClaims.class);
		} catch (Exception ex) {
			throw new IllegalArgumentException("Unable to read token");
		}
	}

	/**
	 * Signed in user of a session.
	 */
	public static class SessionUser {

		private final CognitoClaims claims;

		private final List<String> groups;

		private SessionUser(CognitoClaims claims, List<String> groups) {
			this.claims = claims;
			this.groups = groups;
		}

		/**
		 * Obtains the {@link CognitoClaims}.
		 *
		 * @return {@link CognitoClaims}.
		 */
		public CognitoClaims getClaims() {
			return this.claims;
		}

		/**
		 * Obtains the Cognito groups, used as roles.
		 *
		 * @return Cognito groups.
		 */
		public List<String> getGroups() {
			return this.groups;
		}
	}

	/**
	 * New session.
	 */
	public static class NewSession {

		private final String sessionToken;

		private final SessionUser user;

		private NewSession(String sessionToken, SessionUser user) {
			this.sessionToken = sessionToken;
			this.user = user;
		}

		/**
		 * Obtains the session token, for the cookie. Never log it.
		 *
		 * @return Session token.
		 */
		public String getSessionToken() {
			return this.sessionToken;
		}

		/**
		 * Obtains the signed in user.
		 *
		 * @return {@link SessionUser}.
		 */
		public SessionUser getUser() {
			return this.user;
		}

		@Override
		public String toString() {
			return "NewSession[" + this.user.getClaims().getUsername() + ", token=****]";
		}
	}

	/**
	 * Result of a step of signing in with a user name and password.
	 */
	public static class Started {

		private final NewSession session;

		private final CognitoLogin.Challenge challenge;

		private final String challengeCookie;

		private Started(NewSession session, CognitoLogin.Challenge challenge, String challengeCookie) {
			this.session = session;
			this.challenge = challenge;
			this.challengeCookie = challengeCookie;
		}

		/**
		 * Indicates if an authenticator code is needed to finish signing in.
		 *
		 * @return <code>true</code> if an authenticator code is needed.
		 */
		public boolean isMfaRequired() {
			return this.challenge == CognitoLogin.Challenge.MFA;
		}

		/**
		 * Obtains the further step needed.
		 *
		 * @return {@link CognitoLogin.Challenge}, or <code>null</code> if signed in.
		 */
		public CognitoLogin.Challenge getChallenge() {
			return this.challenge;
		}

		/**
		 * Obtains the session, when signed in.
		 *
		 * @return {@link NewSession}, or <code>null</code> if a further step is
		 *         needed.
		 */
		public NewSession getSession() {
			return this.session;
		}

		/**
		 * Obtains the value of the {@link CognitoSessions#CHALLENGE_COOKIE}, when a
		 * further step is needed.
		 *
		 * @return Value of the cookie, or <code>null</code> if signed in.
		 */
		public String getChallengeCookie() {
			return this.challengeCookie;
		}

		@Override
		public String toString() {
			return "Started[" + (this.challenge == null ? "signed in" : this.challenge) + ", ****]";
		}
	}

	/**
	 * Details to set up an authenticator app.
	 */
	public static class MfaSetup {

		private final String secret;

		private final String uri;

		private MfaSetup(String secret, String uri) {
			this.secret = secret;
			this.uri = uri;
		}

		/**
		 * Obtains the secret, in base32, for typing into an authenticator app.
		 *
		 * @return Secret.
		 */
		public String getSecret() {
			return this.secret;
		}

		/**
		 * Obtains the <code>otpauth://</code> address, for showing as a QR code.
		 *
		 * @return Address for the authenticator app.
		 */
		public String getUri() {
			return this.uri;
		}

		@Override
		public String toString() {
			return "MfaSetup[****]";
		}
	}

	/**
	 * Start of signing in through a third party provider.
	 */
	public static class SignInStart {

		private final String authorizeUrl;

		private final String flowCookie;

		private SignInStart(String authorizeUrl, String flowCookie) {
			this.authorizeUrl = authorizeUrl;
			this.flowCookie = flowCookie;
		}

		/**
		 * Obtains the address to send the browser to.
		 *
		 * @return Address to send the browser to.
		 */
		public String getAuthorizeUrl() {
			return this.authorizeUrl;
		}

		/**
		 * Obtains the value of the {@link CognitoSessions#SIGN_IN_COOKIE}.
		 *
		 * @return Value of the sign in cookie.
		 */
		public String getFlowCookie() {
			return this.flowCookie;
		}

		@Override
		public String toString() {
			return "SignInStart[****]";
		}
	}

	/**
	 * Sign in through a third party provider, read back from its cookie.
	 */
	public static class SignInFlow {

		private final String state;

		private final String codeVerifier;

		private final String returnPath;

		private SignInFlow(String state, String codeVerifier, String returnPath) {
			this.state = state;
			this.codeVerifier = codeVerifier;
			this.returnPath = returnPath;
		}

		/**
		 * Obtains the path in the application to return to.
		 *
		 * @return Path to return to.
		 */
		public String getReturnPath() {
			return this.returnPath;
		}

		@Override
		public String toString() {
			return "SignInFlow[" + this.returnPath + ", ****]";
		}
	}

	/**
	 * {@link KeyValueStore} holding the sessions.
	 */
	private final KeyValueStore store;

	/**
	 * {@link CognitoLogin}.
	 */
	private final CognitoLogin login;

	/**
	 * {@link SessionCipher} to encrypt the tokens.
	 */
	private final SessionCipher cipher;

	/**
	 * Time a session may go unused before it ends.
	 */
	private final Duration idleTimeout;

	/**
	 * {@link Clock}.
	 */
	private final Clock clock;

	/**
	 * Encrypts values to hold in a browser cookie, with a random secret kept in
	 * the cookie and the secret key, so nothing is stored on the server.
	 *
	 * @param binding  Purpose of the cookie, so one cannot be used as another.
	 * @param values   Values.
	 * @param duration Time the values may be used for.
	 * @return Cookie value.
	 */
	private String seal(String binding, Map<String, Object> values, Duration duration) {
		Map<String, Object> sealed = new LinkedHashMap<>(values);
		sealed.put("expires", this.clock.instant().plus(duration).getEpochSecond());
		String cookieSecret = randomValue();
		return cookieSecret + TOKEN_SEPARATOR
				+ this.cipher.forSession(cookieSecret, binding).encrypt(mapper.writeValueAsString(sealed));
	}

	/**
	 * Decrypts values held in a browser cookie by
	 * {@link #seal(String, Map, Duration)}.
	 *
	 * @param binding Purpose of the cookie.
	 * @param cookie  Cookie value.
	 * @return Values, or empty if missing, changed or expired.
	 */
	private Optional<JsonNode> unseal(String binding, String cookie) {
		if ((cookie == null) || (cookie.isBlank())) {
			return Optional.empty();
		}
		int separator = cookie.indexOf(TOKEN_SEPARATOR);
		if (separator <= 0) {
			return Optional.empty();
		}
		JsonNode values;
		try {
			values = mapper.readTree(this.cipher.forSession(cookie.substring(0, separator), binding)
					.decrypt(cookie.substring(separator + 1)));
		} catch (RuntimeException ex) {
			return Optional.empty();
		}
		if (values.path("expires").asLong(0) <= this.clock.instant().getEpochSecond()) {
			return Optional.empty();
		}
		return Optional.of(values);
	}

	/**
	 * Starts signing in with a user name and password. A further step may be
	 * needed: {@link #completeMfa(String, String)} or
	 * {@link #completeNewPassword(String, String)}.
	 *
	 * @param username User name, or verified email.
	 * @param password Password.
	 * @return {@link Started}.
	 * @throws LoginFailedException If fails to sign in.
	 */
	public Started begin(String username, String password) throws LoginFailedException {
		return this.toStarted(this.login.signIn(username, password));
	}

	/**
	 * Starts a session, or holds the waiting sign in in the browser.
	 */
	private Started toStarted(CognitoLogin.LoginStep step) throws LoginFailedException {
		if (step.getChallenge() == null) {
			return new Started(this.startSession(step.getTokens()), null, null);
		}
		Map<String, Object> pending = new LinkedHashMap<>();
		pending.put("challenge", step.getChallenge().name());
		pending.put("username", step.getUsername());
		pending.put("session", step.getChallengeSession());
		return new Started(null, step.getChallenge(), this.seal(CHALLENGE_BINDING, pending, CHALLENGE_DURATION));
	}

	/**
	 * Opens the waiting sign in for a further step.
	 */
	private JsonNode openChallenge(String challengeCookie, CognitoLogin.Challenge challenge)
			throws LoginFailedException {
		Optional<JsonNode> pending = this.unseal(CHALLENGE_BINDING, challengeCookie);
		if (pending.isEmpty() || !challenge.name().equals(pending.get().path("challenge").asString(""))) {
			throw new LoginFailedException(CognitoLogin.SIGN_IN_EXPIRED, null);
		}
		return pending.get();
	}

	/**
	 * Finishes signing in with the code from the user's authenticator app.
	 *
	 * @param challengeCookie Value of the {@link #CHALLENGE_COOKIE}.
	 * @param code            Code from the authenticator app.
	 * @return {@link NewSession}.
	 * @throws MfaCodeException     If the code is wrong. The user may try again.
	 * @throws LoginFailedException If the sign in has expired.
	 */
	public NewSession completeMfa(String challengeCookie, String code) throws LoginFailedException {
		JsonNode pending = this.openChallenge(challengeCookie, CognitoLogin.Challenge.MFA);
		if ((code == null) || (!code.matches("[0-9]{6}"))) {
			throw new MfaCodeException(null);
		}
		return this.startSession(this.login.respondToMfa(pending.path("username").asString(""),
				pending.path("session").asString(""), code));
	}

	/**
	 * Sets the user's own password, on first signing in after an invitation.
	 *
	 * @param challengeCookie Value of the {@link #CHALLENGE_COOKIE}.
	 * @param newPassword     New password.
	 * @return {@link Started}, which may still ask for an authenticator code.
	 * @throws PasswordException    If the password is not acceptable. The user
	 *                              may try again.
	 * @throws LoginFailedException If the sign in has expired.
	 */
	public Started completeNewPassword(String challengeCookie, String newPassword) throws LoginFailedException {
		JsonNode pending = this.openChallenge(challengeCookie, CognitoLogin.Challenge.NEW_PASSWORD);
		if ((newPassword == null) || newPassword.isBlank()) {
			throw new PasswordException(null);
		}
		return this.toStarted(this.login.respondToNewPassword(pending.path("username").asString(""),
				pending.path("session").asString(""), newPassword));
	}

	/**
	 * Changes the signed in user's password.
	 *
	 * @param sessionToken     Session token.
	 * @param previousPassword Current password.
	 * @param newPassword      New password.
	 * @throws LoginFailedException If not signed in, the current password is
	 *                              wrong, or the new one is not acceptable.
	 */
	public void changePassword(String sessionToken, String previousPassword, String newPassword)
			throws LoginFailedException {
		this.login.changePassword(this.accessToken(sessionToken), previousPassword, newPassword);
	}

	/**
	 * Obtains the access token of a session.
	 *
	 * @param sessionToken Session token.
	 * @return Access token.
	 * @throws LoginFailedException If not signed in.
	 */
	private String accessToken(String sessionToken) throws LoginFailedException {
		return this.current(sessionToken).map((values) -> values.get(ACCESS_TOKEN))
				.orElseThrow(() -> new LoginFailedException("Not signed in", null));
	}

	/**
	 * Indicates whether the signed in user is asked for an authenticator code at
	 * sign in.
	 *
	 * @param sessionToken Session token.
	 * @return <code>true</code> if asked for an authenticator code.
	 * @throws LoginFailedException If not signed in.
	 */
	public boolean isMfaEnabled(String sessionToken) throws LoginFailedException {
		return this.login.isSoftwareTokenEnabled(this.accessToken(sessionToken));
	}

	/**
	 * Starts setting up an authenticator app for the signed in user.
	 *
	 * @param sessionToken Session token.
	 * @return {@link MfaSetup}, with the secret for the authenticator app.
	 * @throws LoginFailedException If not signed in.
	 */
	public MfaSetup setUpMfa(String sessionToken) throws LoginFailedException {
		String accessToken = this.accessToken(sessionToken);
		String username = readClaims(accessToken).getUsername();
		String secret = this.login.associateSoftwareToken(accessToken);
		String issuer = this.login.getMfaIssuer();
		String uri = "otpauth://totp/" + uriEncode(issuer) + ":" + uriEncode(username) + "?secret=" + secret
				+ "&issuer=" + uriEncode(issuer) + "&algorithm=SHA1&digits=6&period=30";
		return new MfaSetup(secret, uri);
	}

	/**
	 * Finishes setting up an authenticator app, with a code it shows. From then
	 * on its code is asked for at sign in.
	 *
	 * @param sessionToken Session token.
	 * @param code         Code from the authenticator app.
	 * @throws MfaCodeException     If the code is wrong.
	 * @throws LoginFailedException If not signed in.
	 */
	public void confirmMfa(String sessionToken, String code) throws LoginFailedException {
		if ((code == null) || (!code.matches("[0-9]{6}"))) {
			throw new MfaCodeException(null);
		}
		this.login.verifySoftwareToken(this.accessToken(sessionToken), code);
	}

	/**
	 * Stops asking the signed in user for an authenticator code. Needs the
	 * password and a current code, so a session alone, such as one left open on
	 * a shared computer, cannot turn it off.
	 *
	 * @param sessionToken Session token.
	 * @param password     User's password.
	 * @param code         Code from the authenticator app.
	 * @throws MfaCodeException     If the code is wrong.
	 * @throws LoginFailedException If not signed in, or the password is wrong.
	 */
	public void disableMfa(String sessionToken, String password, String code) throws LoginFailedException {
		String username = readClaims(this.accessToken(sessionToken)).getUsername();

		// Check the password and code by signing in again
		CognitoLogin.LoginStep step = this.login.signIn(username, password);
		LoginTokens tokens;
		if (step.getChallenge() == CognitoLogin.Challenge.NEW_PASSWORD) {
			throw new LoginFailedException("Incorrect password", null);
		} else if (step.isMfaRequired()) {
			if ((code == null) || (!code.matches("[0-9]{6}"))) {
				throw new MfaCodeException(null);
			}
			tokens = this.login.respondToMfa(step.getUsername(), step.getChallengeSession(), code);
		} else {
			tokens = step.getTokens(); // already off
		}

		// Turn off, then discard the tokens of the check
		try {
			this.login.disableSoftwareToken(tokens.getAccessToken());
		} finally {
			this.login.revoke(tokens.getRefreshToken());
		}
	}

	/**
	 * Encodes a part of the authenticator address.
	 *
	 * @param value Value.
	 * @return Encoded value.
	 */
	private static String uriEncode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

	/**
	 * Starts signing in through a third party provider.
	 *
	 * @param providerId Identifier of the provider, such as <code>google</code>.
	 * @param returnPath Path in the application to return to once signed in.
	 *                   Anything other than a path on this site is replaced with
	 *                   <code>/</code>.
	 * @return {@link SignInStart}, or empty if not a provider users may sign in
	 *         through.
	 */
	public Optional<SignInStart> beginSignIn(String providerId, String returnPath) {
		Optional<SignInProvider> provider = this.login.getSignInProvider(providerId);
		if (provider.isEmpty()) {
			return Optional.empty();
		}

		// Random values to tie the return to this browser (state) and this
		// exchange (PKCE)
		String state = randomValue();
		String codeVerifier = randomValue();
		String codeChallenge = codeChallenge(codeVerifier);
		String authorizeUrl = this.login.getAuthorizeUrl(provider.get(), state, codeChallenge);

		// Keep them in the browser, encrypted, so nothing is stored
		Map<String, Object> flow = new LinkedHashMap<>();
		flow.put("state", state);
		flow.put("verifier", codeVerifier);
		flow.put("provider", provider.get().getId());
		flow.put("return", safeReturnPath(returnPath));
		return Optional.of(new SignInStart(authorizeUrl, this.seal(SIGN_IN_BINDING, flow, SIGN_IN_DURATION)));
	}

	/**
	 * Opens the sign in flow from its cookie.
	 *
	 * @param flowCookie Value of the {@link #SIGN_IN_COOKIE}.
	 * @return {@link SignInFlow}, or empty if missing, changed or expired.
	 */
	public Optional<SignInFlow> openSignIn(String flowCookie) {
		Optional<JsonNode> opened = this.unseal(SIGN_IN_BINDING, flowCookie);
		if (opened.isEmpty()) {
			return Optional.empty();
		}
		JsonNode flow = opened.get();
		return Optional.of(new SignInFlow(flow.path("state").asString(""), flow.path("verifier").asString(""),
				safeReturnPath(flow.path("return").asString("/"))));
	}

	/**
	 * Completes signing in through a third party provider, and starts a session.
	 *
	 * @param flow  {@link SignInFlow} from the browser's cookie.
	 * @param state State returned with the code.
	 * @param code  Code returned.
	 * @return {@link NewSession}.
	 * @throws LoginFailedException If the state does not match, or the code is
	 *                              refused.
	 */
	public NewSession completeSignIn(SignInFlow flow, String state, String code) throws LoginFailedException {
		if ((state == null) || (code == null) || (code.isBlank()) || !MessageDigest.isEqual(
				flow.state.getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8))) {
			throw new LoginFailedException("Sign in failed", null);
		}
		return this.startSession(this.login.exchangeCode(code, flow.codeVerifier));
	}

	/**
	 * Creates the PKCE code challenge (RFC 7636 4.2, S256).
	 *
	 * @param codeVerifier Code verifier.
	 * @return Code challenge.
	 */
	public static String codeChallenge(String codeVerifier) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to create PKCE code challenge", ex);
		}
	}

	/**
	 * Ensures the path to return to is on this site, so the sign in cannot send
	 * the browser elsewhere.
	 *
	 * @param returnPath Path to return to.
	 * @return The path if on this site, otherwise <code>/</code>.
	 */
	public static String safeReturnPath(String returnPath) {
		if ((returnPath == null) || (returnPath.length() > 2048) || (!returnPath.startsWith("/"))
				|| (returnPath.startsWith("//")) || (returnPath.startsWith("/\\"))) {
			return "/";
		}
		for (char character : returnPath.toCharArray()) {
			if ((character < 0x21) || (character > 0x7e) || (character == '\\')) {
				return "/";
			}
		}
		return returnPath;
	}

	/**
	 * Instantiate.
	 *
	 * @param store       {@link KeyValueStore} holding the sessions.
	 * @param login       {@link CognitoLogin}.
	 * @param cipher      {@link SessionCipher} to encrypt the tokens.
	 * @param idleTimeout Time a session may go unused before it ends.
	 * @param clock       {@link Clock}.
	 */
	public CognitoSessions(KeyValueStore store, CognitoLogin login, SessionCipher cipher, Duration idleTimeout,
			Clock clock) {
		this.store = store;
		this.login = login;
		this.cipher = cipher;
		this.idleTimeout = idleTimeout;
		this.clock = clock;
	}

	/**
	 * Obtains when the store may remove the session: at its end, or once unused
	 * for the idle timeout, whichever is sooner.
	 *
	 * @param sessionExpiresAt Seconds since the epoch when the session ends.
	 * @param lastUsedAt       Seconds since the epoch when the session was last
	 *                         used.
	 * @return When the store may remove the session.
	 */
	private Instant storeExpiry(long sessionExpiresAt, long lastUsedAt) {
		return Instant.ofEpochSecond(Math.min(sessionExpiresAt, lastUsedAt + this.idleTimeout.getSeconds()));
	}

	/**
	 * Reads a time from the session values.
	 *
	 * @param values Session values.
	 * @param name   Name of the time.
	 * @return Seconds since the epoch, or <code>0</code> if not readable.
	 */
	private static long readTime(Map<String, String> values, String name) {
		try {
			return Long.parseLong(values.get(name));
		} catch (NumberFormatException ex) {
			return 0;
		}
	}

	/**
	 * Encrypts the tokens for storing.
	 *
	 * @param values     Session values, with the tokens readable.
	 * @param encryption {@link SessionCipher.SessionEncryption} for the session.
	 * @return Session values to store.
	 */
	private static Map<String, String> encrypt(Map<String, String> values,
			SessionCipher.SessionEncryption encryption) {
		Map<String, String> stored = new HashMap<>(values);
		for (String name : ENCRYPTED) {
			String value = values.get(name);
			if (value != null) {
				stored.put(name, encryption.encrypt(value));
			}
		}
		return stored;
	}

	/**
	 * Decrypts the stored tokens.
	 *
	 * @param stored     Stored session values.
	 * @param encryption {@link SessionCipher.SessionEncryption} for the session.
	 * @return Session values, with the tokens readable.
	 * @throws IllegalArgumentException If unable to decrypt.
	 */
	private static Map<String, String> decrypt(Map<String, String> stored,
			SessionCipher.SessionEncryption encryption) throws IllegalArgumentException {
		Map<String, String> values = new HashMap<>(stored);
		for (String name : ENCRYPTED) {
			String value = stored.get(name);
			if (value != null) {
				values.put(name, encryption.decrypt(value));
			}
		}
		return values;
	}

	/**
	 * Session opened with its session token.
	 */
	private static class OpenSession {

		private final String storeKey;

		private final SessionCipher.SessionEncryption encryption;

		private final Map<String, String> values;

		private OpenSession(String storeKey, SessionCipher.SessionEncryption encryption,
				Map<String, String> values) {
			this.storeKey = storeKey;
			this.encryption = encryption;
			this.values = values;
		}
	}

	/**
	 * Opens the session. Only a session token holding the right session secret
	 * opens it.
	 *
	 * @param sessionToken Session token from the cookie.
	 * @return {@link OpenSession}, or empty if not a current session or the
	 *         session secret is wrong.
	 */
	private Optional<OpenSession> open(String sessionToken) {
		SessionToken token = parseSessionToken(sessionToken);
		if (token == null) {
			return Optional.empty();
		}
		SessionCipher.SessionEncryption encryption;
		try {
			encryption = this.cipher.forSession(token.sessionSecret, token.storeKey);
		} catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
		Optional<Map<String, String>> stored = this.store.get(token.storeKey);
		if (stored.isEmpty()) {
			return Optional.empty();
		}
		try {
			return Optional.of(new OpenSession(token.storeKey, encryption, decrypt(stored.get(), encryption)));
		} catch (IllegalArgumentException ex) {
			// Wrong session secret, key no longer available, or changed in the store.
			// Not removed, so a request without the session secret cannot end it.
			return Optional.empty();
		}
	}

	/**
	 * Signs in and starts a session.
	 *
	 * @param username User name.
	 * @param password Password.
	 * @return {@link NewSession}.
	 * @throws LoginFailedException If fails to sign in.
	 */
	public NewSession start(String username, String password) throws LoginFailedException {
		return this.startSession(this.login.login(username, password));
	}

	/**
	 * Starts a session for the tokens of a sign in.
	 *
	 * @param tokens {@link LoginTokens}.
	 * @return {@link NewSession}.
	 * @throws LoginFailedException If the tokens are not acceptable.
	 */
	private NewSession startSession(LoginTokens tokens) throws LoginFailedException {

		// Check the token
		SessionUser user = this.toUser(tokens.getAccessToken());
		if (user == null) {
			throw new LoginFailedException("Sign in gave an unexpected token", null);
		}

		// Store the session under a new random id
		Instant now = this.clock.instant();
		Instant sessionExpiresAt = now.plus(SESSION_DURATION);
		Map<String, String> values = new HashMap<>();
		values.put(ACCESS_TOKEN, tokens.getAccessToken());
		values.put(REFRESH_TOKEN, tokens.getRefreshToken());
		values.put(SESSION_EXPIRES_AT, String.valueOf(sessionExpiresAt.getEpochSecond()));
		values.put(LAST_USED_AT, String.valueOf(now.getEpochSecond()));
		Instant storeExpiresAt = this.storeExpiry(sessionExpiresAt.getEpochSecond(), now.getEpochSecond());
		String sessionSecret = randomValue();
		String sessionToken;
		Map<String, String> stored;
		String key;
		do {
			sessionToken = randomValue() + TOKEN_SEPARATOR + sessionSecret;
			key = getStoreKey(sessionToken);
			stored = encrypt(values, this.cipher.forSession(sessionSecret, key));
		} while (!this.store.putIfAbsent(key, stored, storeExpiresAt));
		return new NewSession(sessionToken, user);
	}

	/**
	 * <p>
	 * Reads who a session belongs to, changing nothing: its tokens are not
	 * refreshed, its use not recorded, and it is not removed once ended.
	 * <p>
	 * So a tool may look, such as when the application runs locally to record
	 * who made each request, without changing what the application sees. The
	 * application itself uses {@link #authenticate(String)}.
	 *
	 * @param sessionToken Session token from the cookie.
	 * @return {@link SessionUser}, or empty if not signed in.
	 */
	public Optional<SessionUser> read(String sessionToken) {
		Optional<OpenSession> open = this.open(sessionToken);
		if (open.isEmpty()) {
			return Optional.empty();
		}
		Map<String, String> values = open.get().values;
		long now = this.clock.instant().getEpochSecond();
		if ((readTime(values, SESSION_EXPIRES_AT) <= now)
				|| (readTime(values, LAST_USED_AT) + this.idleTimeout.getSeconds() <= now)) {
			return Optional.empty();
		}
		try {
			// Checked by the application before it was kept
			CognitoClaims claims = readClaims(values.get(ACCESS_TOKEN));
			return Optional.of(new SessionUser(claims, claims.getGroups()));
		} catch (IllegalArgumentException ex) {
			return Optional.empty();
		}
	}

	/**
	 * Obtains the signed in user for the session, refreshing its tokens if needed.
	 *
	 * @param sessionToken Session token from the cookie.
	 * @return {@link SessionUser}, or empty if not signed in.
	 */
	public Optional<SessionUser> authenticate(String sessionToken) {
		return this.current(sessionToken).map((values) -> this.toUser(values.get(ACCESS_TOKEN)));
	}

	/**
	 * Ends the session, and signs the user out of every Cognito session. Does
	 * nothing without the right session secret.
	 *
	 * @param sessionToken Session token from the cookie.
	 */
	public void end(String sessionToken) {
		Optional<Map<String, String>> values = this.current(sessionToken);
		if (values.isEmpty()) {
			return;
		}
		try {
			this.login.logout(values.get().get(ACCESS_TOKEN));
		} catch (LoginFailedException ex) {
			// Already signed out of Cognito
		}
		this.store.delete(getStoreKey(sessionToken));
	}

	/**
	 * Removes the session without signing out of Cognito, such as when replaced
	 * by a new sign in. Does nothing without the right session secret.
	 *
	 * @param sessionToken Session token from the cookie.
	 */
	public void discard(String sessionToken) {
		this.open(sessionToken).ifPresent((session) -> this.store.delete(session.storeKey));
	}

	/**
	 * Obtains the current session values, refreshing the tokens if needed.
	 *
	 * @param sessionToken Session token from the cookie.
	 * @return Session values, or empty if not signed in.
	 */
	private Optional<Map<String, String>> current(String sessionToken) {

		// Open the session
		Optional<OpenSession> open = this.open(sessionToken);
		if (open.isEmpty()) {
			return Optional.empty();
		}
		OpenSession session = open.get();
		Map<String, String> values = session.values;

		// Determine if session has ended, or gone unused too long
		// (the store only removes it in time)
		long now = this.clock.instant().getEpochSecond();
		long sessionExpiresAt = readTime(values, SESSION_EXPIRES_AT);
		long lastUsedAt = readTime(values, LAST_USED_AT);
		if ((sessionExpiresAt <= now) || (lastUsedAt + this.idleTimeout.getSeconds() <= now)) {
			this.store.delete(session.storeKey);
			return Optional.empty();
		}

		// Determine if access token still current, from the token itself
		long accessExpiresAt;
		try {
			Long exp = readClaims(values.get(ACCESS_TOKEN)).getExpiresAt();
			accessExpiresAt = (exp == null) ? 0 : exp;
		} catch (IllegalArgumentException ex) {
			accessExpiresAt = 0;
		}
		if (accessExpiresAt - REFRESH_BEFORE_EXPIRY.getSeconds() > now) {

			// Record use, though not on every request
			if (now - lastUsedAt < LAST_USED_INTERVAL.getSeconds()) {
				return Optional.of(values);
			}
			Map<String, String> used = new HashMap<>(values);
			used.put(LAST_USED_AT, String.valueOf(now));
			if (!this.store.replace(session.storeKey, encrypt(used, session.encryption),
					this.storeExpiry(sessionExpiresAt, now))) {
				return Optional.empty(); // signed out in the meantime
			}
			return Optional.of(used);
		}

		// Refresh the tokens (other failures, such as Cognito being unavailable,
		// are not a reason to end the session)
		LoginTokens tokens;
		try {
			tokens = this.login.refresh(values.get(REFRESH_TOKEN));
		} catch (LoginFailedException ex) {
			this.store.delete(session.storeKey);
			return Optional.empty();
		}
		Map<String, String> refreshed = new HashMap<>(values);
		refreshed.remove("idToken"); // kept by earlier versions
		refreshed.put(ACCESS_TOKEN, tokens.getAccessToken());
		if (tokens.getRefreshToken() != null) {
			refreshed.put(REFRESH_TOKEN, tokens.getRefreshToken()); // rotated
		}
		refreshed.put(LAST_USED_AT, String.valueOf(now));
		if (!this.store.replace(session.storeKey, encrypt(refreshed, session.encryption),
				this.storeExpiry(sessionExpiresAt, now))) {
			return Optional.empty(); // signed out in the meantime
		}
		return Optional.of(refreshed);
	}

	/**
	 * Creates the {@link SessionUser} from the access token.
	 *
	 * @param accessToken Access token.
	 * @return {@link SessionUser}, or <code>null</code> if not a valid token for
	 *         this user pool and client.
	 */
	private SessionUser toUser(String accessToken) {
		try {
			CognitoClaims claims = readClaims(accessToken);
			List<String> groups = this.login.checkClaims(claims);
			return new SessionUser(claims, groups);
		} catch (IllegalArgumentException ex) {
			return null;
		}
	}

	@Override
	public String toString() {
		return "CognitoSessions[" + this.store + "]";
	}

}
