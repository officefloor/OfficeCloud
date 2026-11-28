package net.officefloor.cloud.authentication;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.store.KeyValueStore;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Sign in sessions held on the server, so the browser never sees a token.
 * <p>
 * The browser holds only a random session id, in a cookie. The tokens are kept
 * in a {@link KeyValueStore}, under a hash of the session id, so reading the
 * store does not give usable session ids. The tokens are encrypted by the
 * {@link SessionCipher} before they are stored, so reading the store does not
 * give usable tokens either. Expired access tokens are refreshed here, with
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
	 * Name of the cookie holding the session id.
	 */
	public static final String SESSION_COOKIE = "officecloud_session";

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
	 * Names of the session values.
	 */
	static final String ACCESS_TOKEN = "accessToken", ID_TOKEN = "idToken", REFRESH_TOKEN = "refreshToken",
			ACCESS_EXPIRES_AT = "accessExpiresAt", SESSION_EXPIRES_AT = "sessionExpiresAt";

	/**
	 * Tokens, which are encrypted when stored.
	 */
	static final String[] ENCRYPTED = { ACCESS_TOKEN, ID_TOKEN, REFRESH_TOKEN };

	/**
	 * Generates session ids.
	 */
	private static final SecureRandom random = new SecureRandom();

	/**
	 * Reads the access token claims.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Obtains the key in the {@link KeyValueStore} for the session id.
	 *
	 * @param sessionId Session id.
	 * @return Key in the {@link KeyValueStore}.
	 */
	public static String getStoreKey(String sessionId) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(sessionId.getBytes(StandardCharsets.UTF_8));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to hash session id", ex);
		}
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

		private final String sessionId;

		private final SessionUser user;

		private NewSession(String sessionId, SessionUser user) {
			this.sessionId = sessionId;
			this.user = user;
		}

		/**
		 * Obtains the session id, for the cookie. Never log it.
		 *
		 * @return Session id.
		 */
		public String getSessionId() {
			return this.sessionId;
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
			return "NewSession[" + this.user.getClaims().getUsername() + ", id=****]";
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
	 * {@link Clock}.
	 */
	private final Clock clock;

	/**
	 * Instantiate.
	 *
	 * @param store  {@link KeyValueStore} holding the sessions.
	 * @param login  {@link CognitoLogin}.
	 * @param cipher {@link SessionCipher} to encrypt the tokens.
	 * @param clock  {@link Clock}.
	 */
	public CognitoSessions(KeyValueStore store, CognitoLogin login, SessionCipher cipher, Clock clock) {
		this.store = store;
		this.login = login;
		this.cipher = cipher;
		this.clock = clock;
	}

	/**
	 * Encrypts the tokens for storing.
	 *
	 * @param values Session values, with the tokens readable.
	 * @param key    Store key, binding the tokens to the session.
	 * @return Session values to store.
	 */
	private Map<String, String> encrypt(Map<String, String> values, String key) {
		Map<String, String> stored = new HashMap<>(values);
		for (String name : ENCRYPTED) {
			String value = values.get(name);
			if (value != null) {
				stored.put(name, this.cipher.encrypt(value, key));
			}
		}
		return stored;
	}

	/**
	 * Decrypts the stored tokens.
	 *
	 * @param stored Stored session values.
	 * @param key    Store key, binding the tokens to the session.
	 * @return Session values, with the tokens readable.
	 * @throws IllegalArgumentException If unable to decrypt.
	 */
	private Map<String, String> decrypt(Map<String, String> stored, String key) throws IllegalArgumentException {
		Map<String, String> values = new HashMap<>(stored);
		for (String name : ENCRYPTED) {
			String value = stored.get(name);
			if (value != null) {
				values.put(name, this.cipher.decrypt(value, key));
			}
		}
		return values;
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

		// Sign in and check the token
		LoginTokens tokens = this.login.login(username, password);
		SessionUser user = this.toUser(tokens.getAccessToken());
		if (user == null) {
			throw new LoginFailedException("Sign in gave an unexpected token", null);
		}

		// Store the session under a new random id
		Instant now = this.clock.instant();
		Instant sessionExpiresAt = now.plus(SESSION_DURATION);
		Map<String, String> values = new HashMap<>();
		values.put(ACCESS_TOKEN, tokens.getAccessToken());
		values.put(ID_TOKEN, tokens.getIdToken());
		values.put(REFRESH_TOKEN, tokens.getRefreshToken());
		values.put(ACCESS_EXPIRES_AT, String.valueOf(now.getEpochSecond() + tokens.getExpiresInSeconds()));
		values.put(SESSION_EXPIRES_AT, String.valueOf(sessionExpiresAt.getEpochSecond()));
		String sessionId;
		String key;
		do {
			byte[] bytes = new byte[32];
			random.nextBytes(bytes);
			sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
			key = getStoreKey(sessionId);
		} while (!this.store.putIfAbsent(key, this.encrypt(values, key), sessionExpiresAt));
		return new NewSession(sessionId, user);
	}

	/**
	 * Obtains the signed in user for the session, refreshing its tokens if needed.
	 *
	 * @param sessionId Session id.
	 * @return {@link SessionUser}, or empty if not signed in.
	 */
	public Optional<SessionUser> authenticate(String sessionId) {
		return this.current(sessionId).map((values) -> this.toUser(values.get(ACCESS_TOKEN)));
	}

	/**
	 * Ends the session, and signs the user out of every Cognito session.
	 *
	 * @param sessionId Session id.
	 */
	public void end(String sessionId) {
		Optional<Map<String, String>> values = this.current(sessionId);
		if (values.isPresent()) {
			try {
				this.login.logout(values.get().get(ACCESS_TOKEN));
			} catch (LoginFailedException ex) {
				// Already signed out of Cognito
			}
		}
		this.store.delete(getStoreKey(sessionId));
	}

	/**
	 * Removes the session without signing out of Cognito, such as when replaced
	 * by a new sign in.
	 *
	 * @param sessionId Session id.
	 */
	public void discard(String sessionId) {
		this.store.delete(getStoreKey(sessionId));
	}

	/**
	 * Obtains the current session values, refreshing the tokens if needed.
	 *
	 * @param sessionId Session id.
	 * @return Session values, or empty if not signed in.
	 */
	private Optional<Map<String, String>> current(String sessionId) {
		if ((sessionId == null) || (sessionId.isBlank())) {
			return Optional.empty();
		}

		// Obtain the session
		String key = getStoreKey(sessionId);
		Optional<Map<String, String>> stored = this.store.get(key);
		if (stored.isEmpty()) {
			return Optional.empty();
		}
		Map<String, String> values;
		try {
			values = this.decrypt(stored.get(), key);
		} catch (IllegalArgumentException ex) {
			// Key no longer available, or changed in the store
			this.store.delete(key);
			return Optional.empty();
		}

		// Determine if access token still current
		long now = this.clock.instant().getEpochSecond();
		long accessExpiresAt = Long.parseLong(values.getOrDefault(ACCESS_EXPIRES_AT, "0"));
		if (accessExpiresAt - REFRESH_BEFORE_EXPIRY.getSeconds() > now) {
			return Optional.of(values);
		}

		// Refresh the tokens (other failures, such as Cognito being unavailable,
		// are not a reason to end the session)
		LoginTokens tokens;
		try {
			tokens = this.login.refresh(values.get(REFRESH_TOKEN));
		} catch (LoginFailedException ex) {
			this.store.delete(key);
			return Optional.empty();
		}
		Map<String, String> refreshed = new HashMap<>(values);
		refreshed.put(ACCESS_TOKEN, tokens.getAccessToken());
		refreshed.put(ID_TOKEN, tokens.getIdToken());
		if (tokens.getRefreshToken() != null) {
			refreshed.put(REFRESH_TOKEN, tokens.getRefreshToken()); // rotated
		}
		refreshed.put(ACCESS_EXPIRES_AT, String.valueOf(now + tokens.getExpiresInSeconds()));
		Instant sessionExpiresAt = Instant.ofEpochSecond(Long.parseLong(values.get(SESSION_EXPIRES_AT)));
		this.store.put(key, this.encrypt(refreshed, key), sessionExpiresAt);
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
