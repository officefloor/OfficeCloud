package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.activity.compose.build.ComposeArchitect;
import net.officefloor.activity.compose.build.ComposeEmployer;
import net.officefloor.cloud.authentication.test.AltchaSolver;
import net.officefloor.cloud.authentication.test.CognitoExtension;
import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import net.officefloor.cloud.secrets.Secret;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.mock.MockHttpRequestBuilder;
import net.officefloor.server.http.mock.MockHttpResponse;
import net.officefloor.server.http.mock.MockHttpServer;
import net.officefloor.web.compile.WebCompileOfficeFloor;
import net.officefloor.web.security.HttpAccessControl;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitectEmployer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests creating password users, by sign up and by invitation, and resetting
 * and changing passwords, against AWS Emulator with the emailed codes read
 * back.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoAccountTest {

	private static final String PASSWORD = "Local-Passw0rd!";

	private static final String NEW_PASSWORD = "Another-Passw0rd!";

	private static final String ADMIN = "account-admin";

	private static final String PLAIN = "account-plain";

	private static final ObjectMapper mapper = new ObjectMapper();

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).selfSignUp().emailCodes()
			.user(ADMIN, PASSWORD, "admin").user(PLAIN, PASSWORD);

	@RegisterExtension
	@Order(4)
	static final DynamoDbExtension dynamo = new DynamoDbExtension(emulator)
			.keyValueTable(CognitoHttpSecurity.DEFAULT_SESSIONS_TABLE,
					DynamoDbExtension.TEST_CAPACITY_UNITS, DynamoDbExtension.TEST_CAPACITY_UNITS);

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

	/*
	 * ============================ Sign up ==============================
	 */

	@UsesAwsEmulatorTest
	public void signUp() throws Exception {
		MockHttpResponse signedUp = signUp("new-user", PASSWORD, "new.user@example.com");
		assertEquals(HttpStatus.ACCEPTED, signedUp.getStatus());
		String sentTo = json(signedUp).path("codeSentTo").asString();
		assertTrue(sentTo.contains("***"), "Masked: " + sentTo);
		assertEquals(HttpStatus.UNAUTHORIZED, login("new-user", PASSWORD).getStatus(), "Not yet confirmed");

		// Wrong code
		MockHttpResponse wrong = post("/auth/signup/confirm", Map.of("username", "new-user", "code", "000000"));
		assertEquals(HttpStatus.BAD_REQUEST, wrong.getStatus());
		assertEquals(CognitoLogin.INCORRECT_CODE_OR_USER, json(wrong).path("error").asString());

		// Code from the email
		String code = cognito.emailedCode("new-user");
		assertEquals(HttpStatus.NO_CONTENT,
				post("/auth/signup/confirm", Map.of("username", "new-user", "code", code)).getStatus());

		// Sign in by user name or by email
		assertEquals(HttpStatus.OK, login("new-user", PASSWORD).getStatus());
		assertEquals(HttpStatus.OK, login("new.user@example.com", PASSWORD).getStatus());
	}

	@UsesAwsEmulatorTest
	public void signUpResend() throws Exception {
		signUp("resend-user", PASSWORD, "resend@example.com");
		cognito.emailedCode("resend-user");
		assertEquals(HttpStatus.ACCEPTED, post("/auth/signup/resend", Map.of("username", "resend-user")).getStatus());
		String code = cognito.emailedCode("resend-user");
		assertEquals(HttpStatus.NO_CONTENT,
				post("/auth/signup/confirm", Map.of("username", "resend-user", "code", code)).getStatus());
		assertEquals(HttpStatus.ACCEPTED, post("/auth/signup/resend", Map.of("username", "no-such-user")).getStatus(),
				"Same answer for an unknown user");
	}

	@UsesAwsEmulatorTest
	public void signUpRefused() throws Exception {
		signUp("taken-user", PASSWORD, "taken@example.com");
		MockHttpResponse taken = signUp("taken-user", PASSWORD, "other@example.com");
		assertEquals(HttpStatus.BAD_REQUEST, taken.getStatus());

		MockHttpResponse weak = signUp("weak-user", "short", "weak@example.com");
		assertEquals(HttpStatus.BAD_REQUEST, weak.getStatus());
		assertEquals(PasswordException.PASSWORD_NOT_ACCEPTED, json(weak).path("error").asString());

		assertEquals(HttpStatus.BAD_REQUEST,
				post("/auth/signup", Map.of("username", "missing", "captcha", captcha())).getStatus());

		MockHttpResponse otherSite = server.send(postRequest("/auth/signup").header("Sec-Fetch-Site", "cross-site")
				.entity(mapper.writeValueAsString(
						Map.of("username", "site-user", "password", PASSWORD, "email", "site@example.com"))));
		assertEquals(HttpStatus.FORBIDDEN, otherSite.getStatus());
	}

	@UsesAwsEmulatorTest
	public void signUpNeedsCaptcha() throws Exception {
		Map<String, String> details = Map.of("username", "bot-user", "password", PASSWORD, "email", "bot@example.com");

		// No solution
		MockHttpResponse none = post("/auth/signup", details);
		assertEquals(HttpStatus.BAD_REQUEST, none.getStatus());
		assertEquals(CognitoLoginEndpoints.CAPTCHA_FAILED, json(none).path("error").asString());

		// Made up solution
		Map<String, String> madeUp = new HashMap<>(details);
		madeUp.put("captcha", Base64.getEncoder().encodeToString(
				"{\"algorithm\":\"SHA-256\",\"challenge\":\"x\",\"number\":1,\"salt\":\"s\",\"signature\":\"y\"}"
						.getBytes(StandardCharsets.UTF_8)));
		assertEquals(HttpStatus.BAD_REQUEST, post("/auth/signup", madeUp).getStatus());

		// Solution used once only
		String solution = captcha();
		Map<String, String> solved = new HashMap<>(details);
		solved.put("captcha", solution);
		assertEquals(HttpStatus.ACCEPTED, post("/auth/signup", solved).getStatus());
		Map<String, String> reused = new HashMap<>(details);
		reused.put("username", "bot-user-two");
		reused.put("email", "bot2@example.com");
		reused.put("captcha", solution);
		MockHttpResponse replay = post("/auth/signup", reused);
		assertEquals(HttpStatus.BAD_REQUEST, replay.getStatus());
		assertEquals(CognitoLoginEndpoints.CAPTCHA_FAILED, json(replay).path("error").asString());
	}

	@UsesAwsEmulatorTest
	public void captchaChallenge() throws Exception {
		MockHttpResponse response = server.send(MockHttpServer.mockRequest("/auth/captcha"));
		assertEquals(HttpStatus.OK, response.getStatus());
		assertEquals("no-store", response.getHeader("Cache-Control").getValue());
		JsonNode challenge = json(response);
		assertEquals("SHA-256", challenge.path("algorithm").asString());
		assertEquals(64, challenge.path("challenge").asString().length());
		assertTrue(challenge.path("salt").asString().contains("?expires="));
		assertEquals(64, challenge.path("signature").asString().length());
	}

	/*
	 * ========================== Invitation =============================
	 */

	@UsesAwsEmulatorTest
	public void inviteNeedsAdminRole() throws Exception {
		assertEquals(HttpStatus.UNAUTHORIZED, inviteRequest(null, "nobody-invited", "n@example.com").getStatus(),
				"Not signed in");
		MockHttpResponse plain = inviteRequest(signIn(PLAIN), "plain-invited", "p@example.com");
		assertEquals(HttpStatus.FORBIDDEN, plain.getStatus());
		MockHttpResponse otherSite = server.send(postRequest("/auth/users").header("Sec-Fetch-Site", "cross-site")
				.cookie(CognitoSessions.SESSION_COOKIE, adminSession())
				.entity(mapper.writeValueAsString(Map.of("username", "site-invited", "email", "s@example.com"))));
		assertEquals(HttpStatus.UNAUTHORIZED, otherSite.getStatus(), "Not from another site");
		assertEquals(HttpStatus.BAD_REQUEST, inviteRequest(adminSession(), "", "").getStatus());

		// The Java API checks the role too
		assertThrows(NotPermittedException.class,
				() -> login().invite(accessControl(false), "api-invited", "api@example.com"));
		assertThrows(NotPermittedException.class, () -> login().invite(null, "api-invited", "api@example.com"));
		login().invite(accessControl(true), "api-invited", "api@example.com");
		assertNotNull(cognito.emailedCode("api-invited"));
	}

	@UsesAwsEmulatorTest
	public void invitedUserHasNoRoles() throws Exception {
		invite("roleless-user", "roleless@example.com");
		String temporary = cognito.emailedCode("roleless-user");
		MockHttpResponse signedIn = loginPassword(
				login("roleless-user", temporary).getCookie(CognitoSessions.CHALLENGE_COOKIE).getValue(), PASSWORD);
		assertEquals(HttpStatus.OK, signedIn.getStatus());
		assertEquals(0, json(signedIn).path("groups").size(), "Inviting grants no roles");
	}

	@UsesAwsEmulatorTest
	public void invitation() throws Exception {
		invite("invited-user", "invited@example.com");
		String temporary = cognito.emailedCode("invited-user");
		assertEquals(HttpStatus.BAD_REQUEST, inviteRequest(adminSession(), "invited-user", "again@example.com")
				.getStatus(), "User name taken");

		// First sign in asks for a new password
		MockHttpResponse first = login("invited@example.com", temporary);
		assertEquals(HttpStatus.ACCEPTED, first.getStatus());
		assertEquals("NEW_PASSWORD", json(first).path("challenge").asString());
		String challenge = first.getCookie(CognitoSessions.CHALLENGE_COOKIE).getValue();

		// Password not acceptable, may try again
		MockHttpResponse weak = loginPassword(challenge, "short");
		assertEquals(HttpStatus.BAD_REQUEST, weak.getStatus());
		assertEquals(PasswordException.PASSWORD_NOT_ACCEPTED, json(weak).path("error").asString());

		// Own password signs in
		MockHttpResponse signedIn = loginPassword(challenge, PASSWORD);
		String body = signedIn.getEntity(StandardCharsets.UTF_8);
		assertEquals(HttpStatus.OK, signedIn.getStatus(), body);
		assertEquals("invited-user", mapper.readTree(body).path("username").asString());
		assertNotNull(signedIn.getCookie(CognitoSessions.SESSION_COOKIE));
		assertEquals(0, signedIn.getCookie(CognitoSessions.CHALLENGE_COOKIE).getMaxAge(), "Should clear");
		assertEquals(HttpStatus.OK, login("invited-user", PASSWORD).getStatus());
	}

	@UsesAwsEmulatorTest
	public void newPasswordNeedsWaitingSignIn() throws Exception {
		assertEquals(HttpStatus.UNAUTHORIZED, loginPassword(null, PASSWORD).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED, loginPassword("not-a-cookie", PASSWORD).getStatus());
	}

	/*
	 * ======================== Password reset ===========================
	 */

	@UsesAwsEmulatorTest
	public void resetPassword() throws Exception {
		invite("reset-user", "reset@example.com");
		String temporary = cognito.emailedCode("reset-user");
		loginPassword(login("reset-user", temporary).getCookie(CognitoSessions.CHALLENGE_COOKIE).getValue(),
				PASSWORD);

		// Forgot, by email
		assertEquals(HttpStatus.ACCEPTED,
				post("/auth/password/forgot", Map.of("username", "reset@example.com")).getStatus());
		String code = cognito.emailedCode("reset-user");

		// Wrong code
		MockHttpResponse wrong = post("/auth/password/reset",
				Map.of("username", "reset@example.com", "code", "000000", "password", NEW_PASSWORD));
		assertEquals(HttpStatus.BAD_REQUEST, wrong.getStatus());
		assertEquals(CognitoLogin.INCORRECT_CODE_OR_USER, json(wrong).path("error").asString());

		// Weak password
		MockHttpResponse weak = post("/auth/password/reset",
				Map.of("username", "reset@example.com", "code", code, "password", "short"));
		assertEquals(HttpStatus.BAD_REQUEST, weak.getStatus());

		// Reset
		assertEquals(HttpStatus.NO_CONTENT, post("/auth/password/reset",
				Map.of("username", "reset@example.com", "code", code, "password", NEW_PASSWORD)).getStatus());
		assertEquals(HttpStatus.OK, login("reset@example.com", NEW_PASSWORD).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED, login("reset-user", PASSWORD).getStatus(), "Old password");
	}

	@UsesAwsEmulatorTest
	public void forgotUnknownUserSameAnswer() throws Exception {
		assertEquals(HttpStatus.ACCEPTED,
				post("/auth/password/forgot", Map.of("username", "nobody@example.com")).getStatus());
		assertEquals(HttpStatus.ACCEPTED, post("/auth/password/forgot", Map.of()).getStatus());
		MockHttpResponse reset = post("/auth/password/reset",
				Map.of("username", "nobody@example.com", "code", "123456", "password", NEW_PASSWORD));
		assertEquals(HttpStatus.BAD_REQUEST, reset.getStatus());
		assertEquals(CognitoLogin.INCORRECT_CODE_OR_USER, json(reset).path("error").asString());
	}

	@UsesAwsEmulatorTest
	public void forgotFromOtherSiteRefused() throws Exception {
		MockHttpResponse response = server.send(postRequest("/auth/password/forgot")
				.header("Sec-Fetch-Site", "cross-site").entity(mapper.writeValueAsString(Map.of("username", "x"))));
		assertEquals(HttpStatus.FORBIDDEN, response.getStatus());
	}

	/*
	 * ======================== Password change ==========================
	 */

	@UsesAwsEmulatorTest
	public void changePassword() throws Exception {
		invite("change-user", "change@example.com");
		String temporary = cognito.emailedCode("change-user");
		MockHttpResponse signedIn = loginPassword(
				login("change-user", temporary).getCookie(CognitoSessions.CHALLENGE_COOKIE).getValue(), PASSWORD);
		String session = signedIn.getCookie(CognitoSessions.SESSION_COOKIE).getValue();

		assertEquals(HttpStatus.UNAUTHORIZED, post("/auth/password/change", null,
				Map.of("password", "Wrong-Passw0rd!", "newPassword", NEW_PASSWORD)).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED,
				post("/auth/password/change", session, Map.of("password", "Wrong-Passw0rd!", "newPassword",
						NEW_PASSWORD)).getStatus());
		assertEquals(HttpStatus.BAD_REQUEST, post("/auth/password/change", session,
				Map.of("password", PASSWORD, "newPassword", "short")).getStatus());
		assertEquals(HttpStatus.NO_CONTENT, post("/auth/password/change", session,
				Map.of("password", PASSWORD, "newPassword", NEW_PASSWORD)).getStatus());
		assertEquals(HttpStatus.OK, login("change-user", NEW_PASSWORD).getStatus());
	}

	/*
	 * ========================= Helpers ===========================
	 */

	private static String adminSessionToken;

	private static String adminSession() throws Exception {
		if (adminSessionToken == null) {
			adminSessionToken = signIn(ADMIN);
		}
		return adminSessionToken;
	}

	private static String signIn(String username) throws Exception {
		MockHttpResponse response = login(username, PASSWORD);
		assertEquals(HttpStatus.OK, response.getStatus(), "Should sign in " + username);
		return response.getCookie(CognitoSessions.SESSION_COOKIE).getValue();
	}

	private static MockHttpResponse inviteRequest(String session, String username, String email) throws Exception {
		return post("/auth/users", session, Map.of("username", username, "email", email));
	}

	private static void invite(String username, String email) throws Exception {
		MockHttpResponse response = inviteRequest(adminSession(), username, email);
		assertEquals(HttpStatus.CREATED, response.getStatus(), "Should invite " + username);
	}

	private static String captcha() {
		MockHttpResponse response = server.send(MockHttpServer.mockRequest("/auth/captcha"));
		assertEquals(HttpStatus.OK, response.getStatus(), "Should obtain challenge");
		return AltchaSolver.solve(response.getEntity(StandardCharsets.UTF_8));
	}

	private static MockHttpResponse signUp(String username, String password, String email) throws Exception {
		return post("/auth/signup",
				Map.of("username", username, "password", password, "email", email, "captcha", captcha()));
	}

	private static HttpAccessControl accessControl(boolean isAdmin) {
		return new HttpAccessControl() {
			private static final long serialVersionUID = 1L;

			@Override
			public String getAuthenticationScheme() {
				return "Test";
			}

			@Override
			public Principal getPrincipal() {
				return () -> "test";
			}

			@Override
			public boolean inRole(String role) {
				return isAdmin && "admin".equals(role);
			}
		};
	}

	private static CognitoLogin login() {
		Secret clientSecret = new Secret(CognitoLoginManagedObjectSource.DEFAULT_CLIENT_SECRET,
				cognito.getClient().describeUserPoolClient(
						(request) -> request.userPoolId(cognito.getUserPoolId()).clientId(cognito.getClientId()))
						.userPoolClient().clientSecret());
		return new CognitoLogin(new CognitoLogin.Service(cognito.getClient(), cognito.getUserPoolId(),
				cognito.getClientId(), CognitoLoginManagedObjectSource.DEFAULT_CLIENT_SECRET, cognito.getIssuer()),
				(name) -> clientSecret);
	}

	private static MockHttpRequestBuilder postRequest(String path) {
		return MockHttpServer.mockRequest(path).method(HttpMethod.POST).header("Content-Type", "application/json");
	}

	private static MockHttpResponse post(String path, Map<String, String> body) throws Exception {
		return server.send(postRequest(path).entity(mapper.writeValueAsString(body)));
	}

	private static MockHttpResponse post(String path, String session, Map<String, String> body) throws Exception {
		MockHttpRequestBuilder request = postRequest(path).entity(mapper.writeValueAsString(body));
		if (session != null) {
			request.cookie(CognitoSessions.SESSION_COOKIE, session);
		}
		return server.send(request);
	}

	private static MockHttpResponse login(String username, String password) throws Exception {
		return post("/auth/login", Map.of("username", username, "password", password));
	}

	private static MockHttpResponse loginPassword(String challenge, String password) throws Exception {
		MockHttpRequestBuilder request = postRequest("/auth/login/password")
				.entity(mapper.writeValueAsString(Map.of("password", password)));
		if (challenge != null) {
			request.cookie(CognitoSessions.CHALLENGE_COOKIE, challenge);
		}
		return server.send(request);
	}

	private static JsonNode json(MockHttpResponse response) {
		return mapper.readTree(response.getEntity(StandardCharsets.UTF_8));
	}

}
