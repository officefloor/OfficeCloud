package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.activity.compose.build.ComposeArchitect;
import net.officefloor.activity.compose.build.ComposeEmployer;
import net.officefloor.cloud.authentication.test.CognitoExtension;
import net.officefloor.cloud.authentication.test.Totp;
import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.WritableHttpCookie;
import net.officefloor.server.http.mock.MockHttpRequestBuilder;
import net.officefloor.server.http.mock.MockHttpResponse;
import net.officefloor.server.http.mock.MockHttpServer;
import net.officefloor.web.compile.WebCompileOfficeFloor;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitectEmployer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests MFA with codes from an authenticator app, against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoMfaTest {

	private static final String PASSWORD = "Local-Passw0rd!";

	private static final String[] USERS = { "mfa-setup", "mfa-wrong", "mfa-disable", "mfa-disable-checks",
			"mfa-cookie", "mfa-other-site", "mfa-plain" };

	private static final ObjectMapper mapper = new ObjectMapper();

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = users(new CognitoExtension(emulator, secrets));

	@RegisterExtension
	@Order(4)
	static final DynamoDbExtension dynamo = new DynamoDbExtension(emulator)
			.keyValueTable(CognitoHttpSecurity.DEFAULT_SESSIONS_TABLE,
					DynamoDbExtension.TEST_CAPACITY_UNITS, DynamoDbExtension.TEST_CAPACITY_UNITS);

	private static CognitoExtension users(CognitoExtension extension) {
		for (String user : USERS) {
			extension.user(user, PASSWORD);
		}
		return extension;
	}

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
			office.addOfficeManagedObjectSource("SECRETS", SecretsManagedObjectSource.class.getName())
					.addOfficeManagedObject("SECRETS", ManagedObjectScope.THREAD);
			ComposeArchitect compose = ComposeEmployer.employComposeArchitect(office, context.getOfficeSourceContext());
			HttpSecurityArchitect security = HttpSecurityArchitectEmployer.employHttpSecurityArchitect(
					context.getWebArchitect(), compose, office, context.getOfficeSourceContext());
			CognitoHttpSecurity.addCognitoSecurity("COGNITO", CognitoHttpSecurity.DEFAULT_SESSIONS_TABLE,
					"https://app.example.com", security, office, cognito::configure);
			CognitoHttpSecurity.addLoginEndpoints("/auth", context.getWebArchitect(), office);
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

	@UsesAwsEmulatorTest
	public void setUpThenSignInWithCode() throws Exception {
		String user = "mfa-setup";
		String session = signIn(user);
		assertFalse(json(get("/auth/mfa", session)).path("enabled").asBoolean(), "Off at first");

		// Start set up
		MockHttpResponse setup = post("/auth/mfa/setup", session, Map.of());
		assertEquals(HttpStatus.OK, setup.getStatus());
		assertEquals("no-store", setup.getHeader("Cache-Control").getValue());
		JsonNode details = json(setup);
		String secret = details.path("secret").asString();
		assertTrue(secret.matches("[A-Z2-7]{16,}"), "Base32 secret: " + secret);
		assertEquals("otpauth://totp/OfficeCloud:" + user + "?secret=" + secret
				+ "&issuer=OfficeCloud&algorithm=SHA1&digits=6&period=30", details.path("uri").asString());
		assertFalse(json(get("/auth/mfa", session)).path("enabled").asBoolean(), "Not on until confirmed");

		// Confirm with a code
		waitForFreshStep();
		assertEquals(HttpStatus.BAD_REQUEST,
				post("/auth/mfa/confirm", session, Map.of("code", wrongCode(secret))).getStatus());
		assertEquals(HttpStatus.NO_CONTENT,
				post("/auth/mfa/confirm", session, Map.of("code", Totp.code(secret))).getStatus());
		assertTrue(json(get("/auth/mfa", session)).path("enabled").asBoolean(), "Now on");

		// Sign in now asks for the code
		MockHttpResponse login = login(user, PASSWORD);
		assertEquals(HttpStatus.ACCEPTED, login.getStatus());
		assertEquals("MFA", json(login).path("challenge").asString());
		assertNull(login.getCookie(CognitoSessions.SESSION_COOKIE), "Not signed in yet");
		WritableHttpCookie mfaCookie = login.getCookie(CognitoSessions.CHALLENGE_COOKIE);
		assertNotNull(mfaCookie);
		assertTrue(mfaCookie.isHttpOnly());
		assertTrue(mfaCookie.isSecure());
		assertEquals("/", mfaCookie.getPath());
		assertEquals(CognitoSessions.CHALLENGE_DURATION.getSeconds(), mfaCookie.getMaxAge());
		assertTrue(Arrays.asList(mfaCookie.getExtensions()).contains("SameSite=Strict"));

		// Finish with the code
		MockHttpResponse finished = loginMfa(mfaCookie.getValue(), Totp.nextCode(secret));
		String finishedBody = finished.getEntity(StandardCharsets.UTF_8);
		assertEquals(HttpStatus.OK, finished.getStatus(), finishedBody);
		assertEquals(user, mapper.readTree(finishedBody).path("username").asString());
		assertEquals(0, finished.getCookie(CognitoSessions.CHALLENGE_COOKIE).getMaxAge(), "Should clear");
		String newSession = finished.getCookie(CognitoSessions.SESSION_COOKIE).getValue();
		assertEquals(HttpStatus.OK, get("/auth/me", newSession).getStatus());
	}

	@UsesAwsEmulatorTest
	public void wrongCodeMayBeTriedAgain() throws Exception {
		String user = "mfa-wrong";
		String secret = turnOnMfa(user);
		String mfaCookie = login(user, PASSWORD).getCookie(CognitoSessions.CHALLENGE_COOKIE).getValue();

		MockHttpResponse wrong = loginMfa(mfaCookie, wrongCode(secret));
		assertEquals(HttpStatus.UNAUTHORIZED, wrong.getStatus());
		assertEquals(MfaCodeException.INCORRECT_CODE, json(wrong).path("error").asString());
		assertNull(wrong.getCookie(CognitoSessions.CHALLENGE_COOKIE), "Kept, to try again");
		assertNull(wrong.getCookie(CognitoSessions.SESSION_COOKIE));

		MockHttpResponse badFormat = loginMfa(mfaCookie, "12ab");
		assertEquals(HttpStatus.UNAUTHORIZED, badFormat.getStatus());

		MockHttpResponse right = loginMfa(mfaCookie, Totp.code(secret));
		assertEquals(HttpStatus.OK, right.getStatus(), right.getEntity(StandardCharsets.UTF_8));
	}

	@UsesAwsEmulatorTest
	public void needsTheWaitingSignIn() throws Exception {
		String user = "mfa-cookie";
		String secret = turnOnMfa(user);
		String mfaCookie = login(user, PASSWORD).getCookie(CognitoSessions.CHALLENGE_COOKIE).getValue();

		// No cookie
		MockHttpResponse none = server.send(postRequest("/auth/login/mfa")
				.entity(mapper.writeValueAsString(Map.of("code", Totp.nextCode(secret)))));
		assertEquals(HttpStatus.UNAUTHORIZED, none.getStatus());
		assertEquals(CognitoLogin.SIGN_IN_EXPIRED, json(none).path("error").asString());

		// Changed cookie
		String changed = mfaCookie.substring(0, mfaCookie.length() - 2) + "AA";
		MockHttpResponse tampered = loginMfa(changed, Totp.nextCode(secret));
		assertEquals(HttpStatus.UNAUTHORIZED, tampered.getStatus());
		assertEquals(0, tampered.getCookie(CognitoSessions.CHALLENGE_COOKIE).getMaxAge(), "Should clear");
		assertNull(tampered.getCookie(CognitoSessions.SESSION_COOKIE));
	}

	@UsesAwsEmulatorTest
	public void codeFromOtherSiteRefused() throws Exception {
		String user = "mfa-other-site";
		String secret = turnOnMfa(user);
		String mfaCookie = login(user, PASSWORD).getCookie(CognitoSessions.CHALLENGE_COOKIE).getValue();
		MockHttpResponse response = server.send(postRequest("/auth/login/mfa").header("Sec-Fetch-Site", "cross-site")
				.cookie(CognitoSessions.CHALLENGE_COOKIE, mfaCookie)
				.entity(mapper.writeValueAsString(Map.of("code", Totp.nextCode(secret)))));
		assertEquals(HttpStatus.FORBIDDEN, response.getStatus());
		assertNull(response.getCookie(CognitoSessions.SESSION_COOKIE));
	}

	@UsesAwsEmulatorTest
	public void disableNeedsPasswordAndCode() throws Exception {
		String user = "mfa-disable-checks";
		String secret = turnOnMfa(user);
		String session = signInWithCode(user, Totp.code(secret));

		assertEquals(HttpStatus.BAD_REQUEST, post("/auth/mfa/disable", session, Map.of()).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED, post("/auth/mfa/disable", session,
				Map.of("password", "Wrong-Passw0rd!", "code", Totp.nextCode(secret))).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED,
				post("/auth/mfa/disable", session, Map.of("password", PASSWORD, "code", wrongCode(secret))).getStatus());
		assertTrue(json(get("/auth/mfa", session)).path("enabled").asBoolean(), "Still on");
	}

	@UsesAwsEmulatorTest
	public void disable() throws Exception {
		String user = "mfa-disable";
		String secret = turnOnMfa(user);
		String session = signInWithCode(user, Totp.code(secret));

		MockHttpResponse disabled = post("/auth/mfa/disable", session,
				Map.of("password", PASSWORD, "code", Totp.nextCode(secret)));
		assertEquals(HttpStatus.NO_CONTENT, disabled.getStatus(), disabled.getEntity(StandardCharsets.UTF_8));
		assertFalse(json(get("/auth/mfa", session)).path("enabled").asBoolean(), "Now off");
		assertEquals(HttpStatus.OK, login(user, PASSWORD).getStatus(), "No code needed");
	}

	@UsesAwsEmulatorTest
	public void needsSignIn() {
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(MockHttpServer.mockRequest("/auth/mfa")).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(postRequest("/auth/mfa/setup")).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(postRequest("/auth/mfa/confirm")).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(postRequest("/auth/mfa/disable")).getStatus());
	}

	@UsesAwsEmulatorTest
	public void setUpFromOtherSiteRefused() throws Exception {
		String session = signIn("mfa-plain");
		MockHttpResponse response = server.send(postRequest("/auth/mfa/setup")
				.cookie(CognitoSessions.SESSION_COOKIE, session).header("Sec-Fetch-Site", "cross-site"));
		assertEquals(HttpStatus.UNAUTHORIZED, response.getStatus());
	}

	/*
	 * ========================= Helpers ===========================
	 */

	/**
	 * Waits, if needed, so the codes of the previous, current and next step stay
	 * usable through a test.
	 */
	private static void waitForFreshStep() throws InterruptedException {
		long intoStep = Instant.now().getEpochSecond() % Totp.STEP_SECONDS;
		if (intoStep > 15) {
			Thread.sleep((Totp.STEP_SECONDS - intoStep + 1) * 1000);
		}
	}

	private static String wrongCode(String secret) {
		String right = Totp.code(secret);
		String next = Totp.nextCode(secret);
		String previous = Totp.code(secret, Instant.now().minusSeconds(Totp.STEP_SECONDS));
		for (int i = 0;; i++) {
			String candidate = String.format("%06d", i);
			if (!candidate.equals(right) && !candidate.equals(next) && !candidate.equals(previous)) {
				return candidate;
			}
		}
	}

	/**
	 * <p>
	 * Turns on MFA for a user, using the previous step's code.
	 * <p>
	 * Each code must come from a later step than the last one used, so tests use
	 * the previous step to turn on, the current step to sign in, and the next
	 * step after that.
	 */
	private static String turnOnMfa(String user) throws Exception {
		String session = signIn(user);
		String secret = json(post("/auth/mfa/setup", session, Map.of())).path("secret").asString();
		waitForFreshStep();
		assertEquals(HttpStatus.NO_CONTENT, post("/auth/mfa/confirm", session, Map.of("code", previousCode(secret)))
				.getStatus());
		return secret;
	}

	private static String previousCode(String secret) {
		return Totp.code(secret, Instant.now().minusSeconds(Totp.STEP_SECONDS));
	}

	private static String signIn(String user) throws Exception {
		MockHttpResponse response = login(user, PASSWORD);
		assertEquals(HttpStatus.OK, response.getStatus(), "Should sign in");
		return response.getCookie(CognitoSessions.SESSION_COOKIE).getValue();
	}

	private static String signInWithCode(String user, String code) throws Exception {
		MockHttpResponse login = login(user, PASSWORD);
		assertEquals(HttpStatus.ACCEPTED, login.getStatus());
		MockHttpResponse finished = loginMfa(login.getCookie(CognitoSessions.CHALLENGE_COOKIE).getValue(), code);
		assertEquals(HttpStatus.OK, finished.getStatus(), finished.getEntity(StandardCharsets.UTF_8));
		return finished.getCookie(CognitoSessions.SESSION_COOKIE).getValue();
	}

	private static MockHttpRequestBuilder postRequest(String path) {
		return MockHttpServer.mockRequest(path).method(HttpMethod.POST).header("Content-Type", "application/json");
	}

	private static MockHttpResponse login(String username, String password) throws Exception {
		return server.send(postRequest("/auth/login")
				.entity(mapper.writeValueAsString(Map.of("username", username, "password", password))));
	}

	private static MockHttpResponse loginMfa(String mfaCookie, String code) throws Exception {
		return server.send(postRequest("/auth/login/mfa").cookie(CognitoSessions.CHALLENGE_COOKIE, mfaCookie)
				.entity(mapper.writeValueAsString(Map.of("code", code))));
	}

	private static MockHttpResponse post(String path, String session, Map<String, String> body) throws Exception {
		return server.send(postRequest(path).cookie(CognitoSessions.SESSION_COOKIE, session)
				.entity(mapper.writeValueAsString(body)));
	}

	private static MockHttpResponse get(String path, String session) {
		return server.send(MockHttpServer.mockRequest(path).cookie(CognitoSessions.SESSION_COOKIE, session));
	}

	private static JsonNode json(MockHttpResponse response) {
		return mapper.readTree(response.getEntity(StandardCharsets.UTF_8));
	}

}
