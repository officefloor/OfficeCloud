package net.officefloor.cloud.cognito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.activity.compose.build.ComposeArchitect;
import net.officefloor.activity.compose.build.ComposeEmployer;
import net.officefloor.cloud.cognito.test.CognitoExtension;
import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.dynamodb.DynamoDbKeyValueStore;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.test.managedobject.ManagedObjectLoaderUtil;
import net.officefloor.compile.test.managedobject.ManagedObjectTypeBuilder;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.server.http.WritableHttpCookie;
import net.officefloor.server.http.mock.MockHttpRequestBuilder;
import net.officefloor.server.http.mock.MockHttpResponse;
import net.officefloor.server.http.mock.MockHttpServer;
import net.officefloor.web.compile.WebCompileOfficeFloor;
import net.officefloor.web.security.HttpAccess;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitectEmployer;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tests signing in with Cognito through the standard endpoints, with sessions
 * held on the server, and access to OfficeFloor functions, against AWS
 * Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLoginTest {

	private static final String ADMIN = "admin-user";

	private static final String PLAIN = "plain-user";

	private static final String LEAVER = "leaver";

	private static final String PASSWORD = "Local-Passw0rd!";

	private static final String SESSIONS_TABLE = "test_sessions";

	private static final String HOST = "app.example.com";

	private static final ObjectMapper mapper = new ObjectMapper();

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension().adjust(DynamoDbExtension.TABLE_TYPE,
			DynamoDbExtension.capacity(DynamoDbExtension.TEST_CAPACITY_UNITS, DynamoDbExtension.TEST_CAPACITY_UNITS));

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).user(ADMIN, PASSWORD, "admin")
			.user(PLAIN, PASSWORD).user(LEAVER, PASSWORD).callbackUrl("https://" + HOST + "/auth/callback")
			.signInProvider(new TestProviderSignIn());

	private static MockHttpServer server;

	private static OfficeFloor officeFloor;

	@BeforeAll
	public static void startServer() throws Exception {
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}
		WebCompileOfficeFloor compiler = new WebCompileOfficeFloor();
		compiler.mockHttpServer((mock) -> server = mock);
		compiler.web((context) -> {
			OfficeArchitect office = context.getOfficeArchitect();

			// Secrets, for the app client secret
			office.addOfficeManagedObjectSource("SECRETS", SecretsManagedObjectSource.class.getName())
					.addOfficeManagedObject("SECRETS", ManagedObjectScope.THREAD);

			// Cognito security and the standard sign in endpoints
			ComposeArchitect compose = ComposeEmployer.employComposeArchitect(office, context.getOfficeSourceContext());
			HttpSecurityArchitect security = HttpSecurityArchitectEmployer.employHttpSecurityArchitect(
					context.getWebArchitect(), compose, office, context.getOfficeSourceContext());
			CognitoHttpSecurity.addCognitoSecurity("COGNITO", SESSIONS_TABLE, "https://" + HOST, security,
					office, cognito::configure);
			CognitoHttpSecurity.addLoginEndpoints("/auth", context.getWebArchitect(), office);

			// Application functions needing a role
			context.link(false, "/admin", AdminSection.class);
			context.link(false, "POST", "/admin", AdminSection.class);

			security.informWebArchitect();
		});
		officeFloor = compiler.compileAndOpenOfficeFloor();
	}

	@AfterAll
	public static void stopServer() throws Exception {
		if (officeFloor != null) {
			officeFloor.close();
		}
	}

	/*
	 * ======================= Managed object types =========================
	 */

	@Test
	public void loginSpecification() {
		// No required properties: the user pool is managed unless one is named
		ManagedObjectLoaderUtil.validateSpecification(CognitoLoginManagedObjectSource.class);
	}

	@Test
	public void loginType() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(CognitoLogin.class);
		type.addDependency(CognitoLoginManagedObjectSource.Dependencies.SECRETS, Secrets.class, null);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, CognitoLoginManagedObjectSource.class,
				CognitoLoginManagedObjectSource.PROPERTY_USER_POOL_ID, "us-east-1_test",
				CognitoLoginManagedObjectSource.PROPERTY_CLIENT_ID, "client",
				// This test signs in through a provider, which needs these
				CognitoLoginManagedObjectSource.PROPERTY_DOMAIN_URL, "https://example-app.auth.us-east-1.amazoncognito.com",
				CognitoLoginManagedObjectSource.PROPERTY_CALLBACK_URL, "https://" + HOST + "/auth/callback");
	}

	@Test
	public void sessionsType() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(CognitoSessions.class);
		type.addDependency(CognitoSessionsManagedObjectSource.Dependencies.STORE, KeyValueStore.class, null);
		type.addDependency(CognitoSessionsManagedObjectSource.Dependencies.LOGIN, CognitoLogin.class, null);
		type.addDependency(CognitoSessionsManagedObjectSource.Dependencies.SECRETS, Secrets.class, null);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, CognitoSessionsManagedObjectSource.class);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, CognitoSessionsManagedObjectSource.class,
				CognitoSessionsManagedObjectSource.PROPERTY_IDLE_TIMEOUT_DAYS, "3");
	}

	@Test
	public void awsIssuerFromUserPool() {
		assertEquals("https://cognito-idp.eu-west-2.amazonaws.com/eu-west-2_abc123",
				CognitoLogin.getAwsIssuer("eu-west-2_abc123"));
	}

	@Test
	public void storeKeyFromSessionIdOnly() {
		String key = CognitoSessions.getStoreKey("session-id.session-secret");
		assertEquals("session-id", key, "Should be the session id only");
		assertFalse(key.contains("session-secret"), "Should not contain the session secret");
		assertNotEquals(key, CognitoSessions.getStoreKey("other-id.session-secret"));

		// Not valid session tokens
		for (String token : new String[] { null, "", "no-secret", ".secret", "id.", "a.b.c" }) {
			assertNull(CognitoSessions.getStoreKey(token), "Not valid: " + token);
		}
	}

	/*
	 * ======================= Sign in endpoints =========================
	 */


	@UsesAwsEmulatorTest
	public void tokensKeptOnServer() throws Exception {
		String sessionId = sessionId(PLAIN);

		// Kept under the session id, never the session secret
		KeyValueStore store = store();
		assertEquals(sessionId.substring(0, sessionId.indexOf('.')), CognitoSessions.getStoreKey(sessionId));
		Map<String, String> stored = store.get(CognitoSessions.getStoreKey(sessionId)).orElseThrow();

		// Every value is encrypted, so none can be read or changed in the store
		Map<String, String> session = session(sessionId);
		assertEquals(Set.of(CognitoSessions.ENCRYPTED), stored.keySet(), "Should only hold encrypted values");
		for (String name : CognitoSessions.ENCRYPTED) {
			String value = stored.get(name);
			assertNotNull(value, "Should hold " + name);
			assertTrue(value.startsWith("v2."), name + " must be in the encrypted format");
			assertFalse(value.contains(session.get(name)), name + " must not hold its plain value");
		}

		// Readable with the key
		assertEquals(3, session.get(CognitoSessions.ACCESS_TOKEN).split("\\.").length, "Should hold access token");
		assertNull(session.get("idToken"), "ID token is not kept");

		// Within 4 KB, so one read unit for a strongly consistent read
		int size = 0;
		for (Map.Entry<String, String> entry : store().get(CognitoSessions.getStoreKey(sessionId)).orElseThrow()
				.entrySet()) {
			size += entry.getKey().length() + entry.getValue().length();
		}
		assertTrue(size < 4000, "Session should fit one read unit, but is " + size + " bytes");
	}

	@UsesAwsEmulatorTest
	public void meReturnsUser() throws Exception {
		MockHttpResponse response = get("/auth/me", sessionId(ADMIN));
		assertEquals(HttpStatus.OK, response.getStatus());
		JsonNode me = json(response);
		assertEquals(ADMIN, me.path("username").asString());
		assertFalse(me.path("subject").asString().isEmpty(), "Should give subject");
		assertEquals("admin", me.path("groups").get(0).asString());
	}

	@UsesAwsEmulatorTest
	public void notSignedIn() {
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(MockHttpServer.mockRequest("/auth/me")).getStatus());
	}

	@UsesAwsEmulatorTest
	public void unknownSession() {
		MockHttpResponse response = get("/auth/me", "not-a-session");
		assertEquals(HttpStatus.UNAUTHORIZED, response.getStatus());
		assertEquals(0, response.getCookie(CognitoSessions.SESSION_COOKIE).getMaxAge(), "Should clear cookie");
	}

	@UsesAwsEmulatorTest
	public void bearerTokenNotAccepted() throws Exception {
		String accessToken = session(sessionId(ADMIN)).get(CognitoSessions.ACCESS_TOKEN);
		assertEquals(HttpStatus.UNAUTHORIZED, server
				.send(MockHttpServer.mockRequest("/auth/me").header("Authorization", "Bearer " + accessToken))
				.getStatus(), "Only the session cookie signs in");
	}


	@UsesAwsEmulatorTest
	public void noWayOfSigningInByItself() {
		for (String path : List.of("/auth/login", "/auth/signup", "/auth/password/forgot", "/auth/users")) {
			assertEquals(HttpStatus.NOT_FOUND, server.send(post(path).header("Content-Type", "application/json")
					.entity("{}")).getStatus(), "Only a plug in serves " + path);
		}
		assertEquals(HttpStatus.NOT_FOUND, server.send(MockHttpServer.mockRequest("/auth/captcha")).getStatus());
	}

	@UsesAwsEmulatorTest
	public void newSignInReplacesSession() throws Exception {
		String first = sessionId(PLAIN);
		MockHttpResponse start = server.send(MockHttpServer.mockRequest("/auth/login/" + TestProviderSignIn.ID)
				.cookie(CognitoSessions.SESSION_COOKIE, first));
		String flowCookie = start.getCookie(CognitoSessions.SIGN_IN_COOKIE).getValue();
		java.net.URI returned = java.net.URI.create(cognito.signInAt(start.getHeader("Location").getValue(), PLAIN));
		MockHttpResponse response = server.send(MockHttpServer
				.mockRequest(returned.getRawPath() + "?" + returned.getRawQuery()).header("Sec-Fetch-Site", "cross-site")
				.cookie(CognitoSessions.SIGN_IN_COOKIE, flowCookie).cookie(CognitoSessions.SESSION_COOKIE, first));
		String second = response.getCookie(CognitoSessions.SESSION_COOKIE).getValue();
		assertNotEquals(first, second, "Should be a new session id");
		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", first).getStatus(), "Old session should end");
		assertEquals(HttpStatus.OK, get("/auth/me", second).getStatus());
	}

	@UsesAwsEmulatorTest
	public void removesPerson() throws Exception {
		cognito.getClient().adminUpdateUserAttributes((request) -> request.userPoolId(cognito.getUserPoolId())
				.username(LEAVER).userAttributes((attribute) -> attribute.name("email").value("leaver@example.com"),
						(attribute) -> attribute.name("email_verified").value("true")));
		String subject = CognitoSessions.readClaims(accessToken(sessionId(LEAVER))).getSubject();

		// Signed in on two devices, and another person on theirs
		String phone = sessionId(LEAVER);
		String laptop = sessionId(LEAVER);
		String other = sessionId(PLAIN);
		assertEquals(HttpStatus.OK, get("/auth/me", phone).getStatus());
		assertEquals(HttpStatus.OK, get("/auth/me", laptop).getStatus());

		// Removed, so signed out of both at once, though the access tokens last
		MockHttpResponse removed = remove(LEAVER, sessionId(ADMIN));
		assertEquals(HttpStatus.NO_CONTENT, removed.getStatus(), removed.getEntity(StandardCharsets.UTF_8));
		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", phone).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", laptop).getStatus());
		assertTrue(store().get(CognitoSessions.getStoreKey(phone)).isEmpty(), "Session should be removed");
		assertEquals(HttpStatus.OK, get("/auth/me", other).getStatus(), "Others stay signed in");
		assertEquals(HttpStatus.NOT_FOUND, remove(LEAVER, sessionId(ADMIN)).getStatus(), "Already removed");

		// The email and user name are free again, for a new person
		addPerson(LEAVER, "leaver@example.com");
		String again = sessionId(LEAVER);
		assertEquals(HttpStatus.OK, get("/auth/me", again).getStatus());
		assertNotEquals(subject, CognitoSessions.readClaims(accessToken(again)).getSubject());
	}

	@UsesAwsEmulatorTest
	public void removingPersonRefused() throws Exception {
		assertEquals(HttpStatus.UNAUTHORIZED,
				server.send(MockHttpServer.mockRequest("/auth/users/" + PLAIN).method(HttpMethod.DELETE)).getStatus());
		assertEquals(HttpStatus.FORBIDDEN, remove(ADMIN, sessionId(PLAIN)).getStatus(), "Not an administrator");
		assertEquals(HttpStatus.NOT_FOUND, remove("no-such-person", sessionId(ADMIN)).getStatus());

		// From another site
		assertEquals(HttpStatus.UNAUTHORIZED,
				server.send(MockHttpServer.mockRequest("/auth/users/" + PLAIN).method(HttpMethod.DELETE)
						.header("Sec-Fetch-Site", "cross-site")
						.cookie(CognitoSessions.SESSION_COOKIE, sessionId(ADMIN))).getStatus());

		// Never themselves, so there is always an administrator
		String admin = sessionId(ADMIN);
		assertEquals(HttpStatus.CONFLICT, remove(ADMIN, admin).getStatus());
		assertEquals(HttpStatus.OK, get("/auth/me", admin).getStatus());
		assertEquals(HttpStatus.OK, get("/auth/me", sessionId(PLAIN)).getStatus(), "None removed");
	}

	private static MockHttpResponse remove(String username, String sessionId) {
		return server.send(MockHttpServer.mockRequest("/auth/users/" + username).method(HttpMethod.DELETE)
				.header("Sec-Fetch-Site", "same-origin").cookie(CognitoSessions.SESSION_COOKIE, sessionId));
	}

	private static void addPerson(String username, String email) {
		cognito.getClient()
				.adminCreateUser((request) -> request.userPoolId(cognito.getUserPoolId()).username(username)
						.messageAction("SUPPRESS")
						.userAttributes((attribute) -> attribute.name("email").value(email),
								(attribute) -> attribute.name("email_verified").value("true")));
		cognito.getClient().adminSetUserPassword((request) -> request.userPoolId(cognito.getUserPoolId())
				.username(username).password(PASSWORD).permanent(true));
	}

	@UsesAwsEmulatorTest
	public void refreshesExpiredAccessToken() throws Exception {
		String sessionId = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		KeyValueStore store = store();

		// Access token that has expired, by its own claim
		Map<String, String> session = new HashMap<>(store.get(key).orElseThrow());
		session.put(CognitoSessions.ACCESS_TOKEN, encryption(sessionId).encrypt(expired(accessToken(sessionId))));
		store.put(key, session, Instant.now().plusSeconds(3600));

		// Request refreshes it on the server
		assertEquals(HttpStatus.OK, get("/auth/me", sessionId).getStatus());
		long exp = CognitoSessions.readClaims(accessToken(sessionId)).getExpiresAt();
		assertTrue(exp > Instant.now().getEpochSecond(), "Should hold a fresh access token");
	}

	@UsesAwsEmulatorTest
	public void failedRefreshEndsSession() throws Exception {
		String sessionId = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		KeyValueStore store = store();

		// Expired access token and a refresh token Cognito refuses
		Map<String, String> session = new HashMap<>(store.get(key).orElseThrow());
		session.put(CognitoSessions.ACCESS_TOKEN, encryption(sessionId).encrypt(expired(accessToken(sessionId))));
		session.put(CognitoSessions.REFRESH_TOKEN, encryption(sessionId).encrypt("not-a-refresh-token"));
		store.put(key, session, Instant.now().plusSeconds(3600));

		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", sessionId).getStatus());
		assertTrue(store.get(key).isEmpty(), "Session should be removed");
	}

	@UsesAwsEmulatorTest
	public void expiredSessionEnds() throws Exception {
		String sessionId = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		KeyValueStore store = store();

		// Session past its end, though still in the store
		Map<String, String> session = new HashMap<>(store.get(key).orElseThrow());
		session.put(CognitoSessions.SESSION_EXPIRES_AT,
				encryption(sessionId).encrypt(String.valueOf(Instant.now().getEpochSecond() - 1)));
		store.put(key, session, Instant.now().plusSeconds(3600));

		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", sessionId).getStatus());
		assertTrue(store.get(key).isEmpty(), "Session should be removed");
	}

	@UsesAwsEmulatorTest
	public void idleSessionEnds() throws Exception {
		String sessionId = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		KeyValueStore store = store();

		// Last used longer ago than the idle timeout
		long lastUsed = Instant.now().minus(CognitoSessions.DEFAULT_IDLE_TIMEOUT).getEpochSecond() - 1;
		Map<String, String> session = new HashMap<>(store.get(key).orElseThrow());
		session.put(CognitoSessions.LAST_USED_AT, encryption(sessionId).encrypt(String.valueOf(lastUsed)));
		store.put(key, session, Instant.now().plusSeconds(3600));

		MockHttpResponse me = get("/auth/me", sessionId);
		assertEquals(HttpStatus.UNAUTHORIZED, me.getStatus(), me.getEntity(StandardCharsets.UTF_8));
		assertTrue(store.get(key).isEmpty(), "Session should be removed");
	}

	@UsesAwsEmulatorTest
	public void useIsRecorded() throws Exception {
		String sessionId = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		KeyValueStore store = store();

		// Last used more than the recording interval ago
		long lastUsed = Instant.now().minus(CognitoSessions.LAST_USED_INTERVAL).getEpochSecond() - 60;
		Map<String, String> session = new HashMap<>(store.get(key).orElseThrow());
		session.put(CognitoSessions.LAST_USED_AT, encryption(sessionId).encrypt(String.valueOf(lastUsed)));
		store.put(key, session, Instant.now().plusSeconds(3600));

		// Use is recorded, and the store keeps it for the idle timeout from now
		assertEquals(HttpStatus.OK, get("/auth/me", sessionId).getStatus());
		long recorded = Long.parseLong(session(sessionId).get(CognitoSessions.LAST_USED_AT));
		assertTrue(recorded >= Instant.now().getEpochSecond() - 60, "Should record use");
		long storeExpiry = storeExpiry(key);
		long idleEnd = Instant.now().plus(CognitoSessions.DEFAULT_IDLE_TIMEOUT).getEpochSecond();
		assertTrue(Math.abs(storeExpiry - idleEnd) < 120, "Store should keep it for the idle timeout");
	}

	@UsesAwsEmulatorTest
	public void recentUseNotWritten() throws Exception {
		String sessionId = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		String stored = store().get(key).orElseThrow().get(CognitoSessions.LAST_USED_AT);

		// Used again within the interval, so no write
		assertEquals(HttpStatus.OK, get("/auth/me", sessionId).getStatus());
		assertEquals(stored, store().get(key).orElseThrow().get(CognitoSessions.LAST_USED_AT),
				"Should not write on every request");
	}

	@UsesAwsEmulatorTest
	public void storeRemovesIdleSessions() throws Exception {
		String key = CognitoSessions.getStoreKey(sessionId(PLAIN));
		long idleEnd = Instant.now().plus(CognitoSessions.DEFAULT_IDLE_TIMEOUT).getEpochSecond();
		assertTrue(Math.abs(storeExpiry(key) - idleEnd) < 120,
				"Store should remove the session once idle, before its 30 day end");
	}

	@UsesAwsEmulatorTest
	public void storedValuesCannotBeChanged() throws Exception {
		String sessionId = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		KeyValueStore store = store();

		// Without the keys, a plain value cannot replace an encrypted one
		Map<String, String> session = new HashMap<>(store.get(key).orElseThrow());
		session.put(CognitoSessions.SESSION_EXPIRES_AT, String.valueOf(Long.MAX_VALUE));
		store.put(key, session, Instant.now().plusSeconds(3600));
		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", sessionId).getStatus());
	}

	@UsesAwsEmulatorTest
	public void sessionSecretNotStored() throws Exception {
		String sessionToken = sessionId(PLAIN);
		String sessionSecret = sessionToken.substring(sessionToken.indexOf('.') + 1);
		String key = CognitoSessions.getStoreKey(sessionToken);
		assertFalse(key.contains(sessionSecret), "Store key must not hold the session secret");
		for (String value : store().get(key).orElseThrow().values()) {
			assertFalse(value.contains(sessionSecret), "Store must not hold the session secret");
		}
	}

	@UsesAwsEmulatorTest
	public void secretKeyWithoutSessionSecretCannotDecrypt() throws Exception {
		String sessionToken = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionToken);
		String stored = store().get(key).orElseThrow().get(CognitoSessions.ACCESS_TOKEN);

		// Has the secret key and the store, but guesses the session secret
		SessionCipher.SessionEncryption guess = cipher().forSession(SessionCipher.generateKey().replace('+', '-')
				.replace('/', '_').replace("=", ""), key);
		assertThrows(IllegalArgumentException.class, () -> guess.decrypt(stored));
		assertEquals(3, encryption(sessionToken).decrypt(stored).split("\\.").length,
				"Opens with the session secret");
	}

	@UsesAwsEmulatorTest
	public void wrongSessionSecretRefused() throws Exception {
		String sessionToken = sessionId(PLAIN);
		String sessionId = sessionToken.substring(0, sessionToken.indexOf('.'));
		String wrong = sessionId + "." + sessionId(PLAIN).substring(sessionToken.indexOf('.') + 1);

		// Right session id, wrong session secret
		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", wrong).getStatus());
		assertEquals(HttpStatus.NO_CONTENT,
				server.send(post("/auth/logout").cookie(CognitoSessions.SESSION_COOKIE, wrong)).getStatus());

		// Without the session secret the session cannot be ended
		assertEquals(HttpStatus.OK, get("/auth/me", sessionToken).getStatus(), "Session should remain");
	}

	@UsesAwsEmulatorTest
	public void tokensMovedToOtherSessionRefused() throws Exception {
		String sessionToken = sessionId(ADMIN);
		KeyValueStore store = store();
		Map<String, String> stored = store.get(CognitoSessions.getStoreKey(sessionToken)).orElseThrow();

		// Copy the encrypted tokens to another session id, with the same session secret
		String madeUp = "made-up-session" + sessionToken.substring(sessionToken.indexOf('.'));
		store.put(CognitoSessions.getStoreKey(madeUp), stored, Instant.now().plusSeconds(3600));
		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", madeUp).getStatus(),
				"Tokens are bound to their session");
	}

	@UsesAwsEmulatorTest
	public void looksUpWhoASessionBelongsToChangingNothing() throws Exception {
		String sessionId = sessionId(ADMIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		Map<String, String> stored = store().get(key).orElseThrow();
		long expiry = storeExpiry(key);
		try (net.officefloor.cloud.cloudformation.SessionLookupType.Sessions sessions = new CognitoSessionLookupType()
				.open(Map.of(CognitoSessionLookupType.TABLE, SESSIONS_TABLE, CognitoSessionLookupType.KEY_SECRET,
						SessionCipher.DEFAULT_KEY_SECRET, CognitoSessionLookupType.IDLE_TIMEOUT_DAYS, 7), context())) {

			// Who it belongs to, as the application sees them
			net.officefloor.cloud.cloudformation.SessionLookupType.SignedIn signedIn = sessions
					.signedIn(Map.of("other", "1", CognitoSessions.SESSION_COOKIE, sessionId)).orElseThrow();
			assertEquals(ADMIN, signedIn.user());
			assertEquals(java.util.List.of("admin"), signedIn.groups());
			assertEquals(stored, store().get(key).orElseThrow(), "Looking changes nothing");
			assertEquals(expiry, storeExpiry(key), "Use not recorded");

			// Not signed in
			assertTrue(sessions.signedIn(Map.of()).isEmpty(), "No session");
			assertTrue(sessions.signedIn(Map.of(CognitoSessions.SESSION_COOKIE, key + ".not-its-secret")).isEmpty(),
					"Only with the session's own secret");
			server.send(post("/auth/logout").cookie(CognitoSessions.SESSION_COOKIE, sessionId));
			assertTrue(sessions.signedIn(Map.of(CognitoSessions.SESSION_COOKIE, sessionId)).isEmpty(), "Ended");
		}
	}

	@UsesAwsEmulatorTest
	public void logout() throws Exception {
		String sessionId = sessionId(PLAIN);
		String key = CognitoSessions.getStoreKey(sessionId);
		String refreshToken = session(sessionId).get(CognitoSessions.REFRESH_TOKEN);

		// Sign out clears the cookie and the session
		MockHttpResponse loggedOut = server.send(post("/auth/logout").cookie(CognitoSessions.SESSION_COOKIE, sessionId));
		assertEquals(HttpStatus.NO_CONTENT, loggedOut.getStatus());
		WritableHttpCookie cleared = loggedOut.getCookie(CognitoSessions.SESSION_COOKIE);
		assertEquals(0, cleared.getMaxAge(), "Should clear cookie");
		assertTrue(cleared.isSecure() && "/".equals(cleared.getPath()) && (cleared.getDomain() == null),
				"Browser only accepts clearing a __Host- cookie that meets its rules");
		assertTrue(store().get(key).isEmpty(), "Session should be removed");
		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", sessionId).getStatus());

		// Signed out of Cognito too, so the refresh token no longer works
		String clientSecret = secret(CognitoLoginManagedObjectSource.DEFAULT_CLIENT_SECRET);
		boolean isRefreshed;
		try {
			cognito.getClient().getTokensFromRefreshToken((request) -> request.clientId(cognito.getClientId())
					.clientSecret(clientSecret).refreshToken(refreshToken));
			isRefreshed = true;
		} catch (Exception ex) {
			isRefreshed = false;
		}
		assertFalse(isRefreshed, "Refresh token should be revoked");
	}

	@UsesAwsEmulatorTest
	public void logoutWithoutSession() {
		MockHttpResponse response = server.send(post("/auth/logout"));
		assertEquals(HttpStatus.NO_CONTENT, response.getStatus());
	}

	/*
	 * ======================= Access to functions =========================
	 */

	@UsesAwsEmulatorTest
	public void adminRole() throws Exception {
		get("/admin", sessionId(ADMIN)).assertResponse(200, "ADMIN");
		assertEquals(HttpStatus.FORBIDDEN, get("/admin", sessionId(PLAIN)).getStatus(),
				"Should not have admin role");
	}

	@UsesAwsEmulatorTest
	public void changeFromOtherSiteRefused() throws Exception {
		String sessionId = sessionId(ADMIN);
		assertEquals(HttpStatus.OK, server.send(post("/admin").header("Host", HOST).header("Origin", "https://" + HOST)
				.cookie(CognitoSessions.SESSION_COOKIE, sessionId)).getStatus(), "Same site is allowed");
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(post("/admin").header("Host", HOST)
				.header("Origin", "https://evil.example").cookie(CognitoSessions.SESSION_COOKIE, sessionId))
				.getStatus(), "Other site is refused");
	}

	@UsesAwsEmulatorTest
	public void behindCloudFront() throws Exception {
		String sessionId = sessionId(ADMIN);

		// Behind CloudFront, the Host is the function URL's own name
		String functionHost = "abc123.lambda-url.us-east-1.on.aws";
		assertEquals(HttpStatus.OK, server.send(post("/admin").header("Host", functionHost)
				.header("Origin", "https://" + HOST).cookie(CognitoSessions.SESSION_COOKIE, sessionId)).getStatus(),
				"Application's origin is allowed");
		assertEquals(HttpStatus.UNAUTHORIZED,
				server.send(post("/admin").header("Host", functionHost).header("Origin", "https://" + functionHost)
						.cookie(CognitoSessions.SESSION_COOKIE, sessionId)).getStatus(),
				"Only the configured origins are allowed");
	}

	@UsesAwsEmulatorTest
	public void fetchSiteRefusesOtherSites() throws Exception {
		String sessionId = sessionId(ADMIN);
		assertEquals(HttpStatus.OK, server.send(post("/admin").header("Sec-Fetch-Site", "same-origin")
				.cookie(CognitoSessions.SESSION_COOKIE, sessionId)).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(post("/admin").header("Sec-Fetch-Site", "cross-site")
				.cookie(CognitoSessions.SESSION_COOKIE, sessionId)).getStatus(), "Refused even without Origin");
	}

	/*
	 * ======================= Helpers =========================
	 */

	private static String secret(String name) {
		return secrets.getSsmClient().getParameter(
				(request) -> request.name(secrets.getParameterPath() + name).withDecryption(true))
				.parameter().value();
	}

	private static SessionCipher cipher() {
		return new SessionCipher(
				new SessionCipher.Key(SessionCipher.DEFAULT_KEY_SECRET, secret(SessionCipher.DEFAULT_KEY_SECRET)), null);
	}

	private static long storeExpiry(String key) {
		return Long.parseLong(dynamoClient()
				.getItem((request) -> request.tableName(sessionsTable()).key(Map.of(DynamoDbKeyValueStore.KEY_ATTRIBUTE,
						AttributeValue.fromS(key))))
				.item().get(DynamoDbKeyValueStore.EXPIRES_AT_ATTRIBUTE).n());
	}

	private static String accessToken(String sessionToken) {
		return session(sessionToken).get(CognitoSessions.ACCESS_TOKEN);
	}

	/**
	 * Changes the token's expiry claim to the past. Only the server can store it,
	 * as it must be encrypted with the session's keys.
	 */
	private static String expired(String token) {
		String[] parts = token.split("\\.");
		ObjectNode claims = (ObjectNode) mapper
				.readTree(Base64.getUrlDecoder().decode(parts[1]));
		claims.put("exp", Instant.now().getEpochSecond() - 1);
		String payload = Base64.getUrlEncoder().withoutPadding()
				.encodeToString(mapper.writeValueAsBytes(claims));
		return parts[0] + "." + payload + "." + parts[2];
	}

	private static SessionCipher.SessionEncryption encryption(String sessionToken) {
		String sessionSecret = sessionToken.substring(sessionToken.indexOf('.') + 1);
		return cipher().forSession(sessionSecret, CognitoSessions.getStoreKey(sessionToken));
	}

	private static Map<String, String> session(String sessionToken) {
		String key = CognitoSessions.getStoreKey(sessionToken);
		SessionCipher.SessionEncryption encryption = encryption(sessionToken);
		Map<String, String> session = new HashMap<>(store().get(key).orElseThrow());
		for (String name : CognitoSessions.ENCRYPTED) {
			session.put(name, encryption.decrypt(session.get(name)));
		}
		return session;
	}

	/**
	 * What a local run gives, once the application is deployed to the emulator.
	 */
	private static net.officefloor.cloud.cloudformation.AfterDeploymentContext context() {
		return new net.officefloor.cloud.cloudformation.AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				return emulator.getDeployment().getSetting(name);
			}

			@Override
			public <B extends software.amazon.awssdk.awscore.client.builder.AwsClientBuilder<B, C> & software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder<B, C>, C> B configure(
					B builder) {
				return emulator.configure(builder);
			}

			@Override
			public java.util.Optional<java.net.URI> getEndpoint() {
				return java.util.Optional.of(emulator.getEndpoint());
			}

			@Override
			public String readSecret(String name) {
				return secret(name);
			}

			@Override
			public void writeSecret(String name, String value) {
				throw new UnsupportedOperationException("Only reads");
			}
		};
	}

	private static DynamoDbClient dynamoClient;

	private static DynamoDbClient dynamoClient() {
		if (dynamoClient == null) {
			dynamoClient = emulator.client(DynamoDbClient.builder());
		}
		return dynamoClient;
	}

	private static KeyValueStore store() {
		return new DynamoDbKeyValueStore(dynamoClient(), sessionsTable(), Clock.systemUTC());
	}

	/**
	 * Obtains the sessions table as deployed, named after the stack.
	 */
	private static String sessionsTable() {
		return emulator.getDeployment().getSetting(DynamoDbKeyValueStore.tableSetting(SESSIONS_TABLE));
	}

	private static MockHttpRequestBuilder post(String path) {
		return MockHttpServer.mockRequest(path).method(HttpMethod.POST);
	}

	/**
	 * Signs in through the code flow, as the base offers no way of signing in by
	 * itself.
	 */
	private static String sessionId(String username) throws Exception {
		MockHttpResponse start = server.send(MockHttpServer.mockRequest("/auth/login/" + TestProviderSignIn.ID));
		assertEquals(HttpStatus.SEE_OTHER, start.getStatus(), "Should send the browser to sign in");
		String flowCookie = start.getCookie(CognitoSessions.SIGN_IN_COOKIE).getValue();
		java.net.URI returned = java.net.URI
				.create(cognito.signInAt(start.getHeader("Location").getValue(), username));
		MockHttpResponse response = server.send(MockHttpServer
				.mockRequest(returned.getRawPath() + "?" + returned.getRawQuery())
				.header("Sec-Fetch-Site", "cross-site").cookie(CognitoSessions.SIGN_IN_COOKIE, flowCookie));
		assertEquals(HttpStatus.OK, response.getStatus(), "Should sign in: " + response.getEntity(null));
		return response.getCookie(CognitoSessions.SESSION_COOKIE).getValue();
	}

	private static MockHttpResponse get(String path, String sessionId) {
		return server.send(MockHttpServer.mockRequest(path).cookie(CognitoSessions.SESSION_COOKIE, sessionId));
	}

	private static JsonNode json(MockHttpResponse response) {
		return mapper.readTree(response.getEntity(StandardCharsets.UTF_8));
	}

	/*
	 * ======================= Application section =========================
	 */

	public static class AdminSection {
		@HttpAccess(ifRole = "admin")
		public void service(ServerHttpConnection connection) throws Exception {
			connection.getResponse().getEntityWriter().write("ADMIN");
		}
	}

}
