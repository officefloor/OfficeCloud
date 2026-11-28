package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.activity.compose.build.ComposeArchitect;
import net.officefloor.activity.compose.build.ComposeEmployer;
import net.officefloor.cloud.authentication.provider.AmazonSignIn;
import net.officefloor.cloud.authentication.provider.AppleSignIn;
import net.officefloor.cloud.authentication.provider.FacebookSignIn;
import net.officefloor.cloud.authentication.provider.GoogleSignIn;
import net.officefloor.cloud.authentication.provider.LinkedInSignIn;
import net.officefloor.cloud.authentication.provider.SignInProvider;
import net.officefloor.cloud.authentication.test.CognitoExtension;
import net.officefloor.cloud.authentication.test.LocalHostedLogin;
import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.WritableHttpCookie;
import net.officefloor.server.http.mock.MockHttpRequestBuilder;
import net.officefloor.server.http.mock.MockHttpResponse;
import net.officefloor.server.http.mock.MockHttpServer;
import net.officefloor.web.compile.WebCompileOfficeFloor;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitectEmployer;
import software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.OAuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolClientType;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests signing in through third party providers, such as Google, against AWS
 * Emulator, with Cognito's hosted sign in stood in for by
 * {@link LocalHostedLogin}.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoProviderSignInTest {

	private static final String USER = "social-user";

	private static final String PASSWORD = "Local-Passw0rd!";

	private static final String CALLBACK = "https://app.example.com/auth/callback";

	private static final ObjectMapper mapper = new ObjectMapper();

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).user(USER, PASSWORD)
			.callbackUrl(CALLBACK).signInProvider(new GoogleSignIn(), new FacebookSignIn(), new AppleSignIn(),
					new AmazonSignIn(), new LinkedInSignIn());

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
	 * ======================= User pool set up =========================
	 */

	@UsesAwsEmulatorTest
	public void providersInUserPool() {
		for (SignInProvider provider : List.of(new GoogleSignIn(), new FacebookSignIn(), new AppleSignIn(),
				new AmazonSignIn(), new LinkedInSignIn())) {
			IdentityProviderType stored = cognito.getClient().describeIdentityProvider(
					(request) -> request.userPoolId(cognito.getUserPoolId()).providerName(provider.getName()))
					.identityProvider();
			assertEquals(provider.getProviderType(), stored.providerType(), provider.getId());
			assertEquals(provider.getAuthorizeScopes(),
					stored.providerDetails().get(SignInProvider.AUTHORIZE_SCOPES), provider.getId());
			assertEquals("email", stored.attributeMapping().get("email"), provider.getId());
		}
	}

	@UsesAwsEmulatorTest
	public void appClientUsesCodeFlow() {
		UserPoolClientType client = cognito.getClient().describeUserPoolClient(
				(request) -> request.userPoolId(cognito.getUserPoolId()).clientId(cognito.getClientId()))
				.userPoolClient();
		assertTrue(client.allowedOAuthFlowsUserPoolClient());
		assertEquals(List.of(OAuthFlowType.CODE), client.allowedOAuthFlows(), "Code flow only");
		assertEquals(Set.of("openid", "email", "profile"), Set.copyOf(client.allowedOAuthScopes()));
		assertEquals(List.of(CALLBACK), client.callbackURLs());
		assertEquals(Set.of("Google", "Facebook", "SignInWithApple", "LoginWithAmazon", "LinkedIn"),
				Set.copyOf(client.supportedIdentityProviders()));
	}

	/*
	 * ========================= Sign in flow ===========================
	 */

	@UsesAwsEmulatorTest
	public void redirectsToCognito() {
		MockHttpResponse response = server.send(MockHttpServer.mockRequest("/auth/login/google"));
		assertEquals(HttpStatus.SEE_OTHER, response.getStatus());
		assertEquals("no-store", response.getHeader("Cache-Control").getValue());

		// Sent to Cognito, naming the provider, with state and PKCE
		String location = response.getHeader("Location").getValue();
		assertTrue(location.startsWith(LocalHostedLogin.AUTHORIZE_ENDPOINT + "?"), location);
		Map<String, String> parameters = LocalHostedLogin.queryParameters(location);
		assertEquals("code", parameters.get("response_type"));
		assertEquals("Google", parameters.get("identity_provider"));
		assertEquals(cognito.getClientId(), parameters.get("client_id"));
		assertEquals(CALLBACK, parameters.get("redirect_uri"));
		assertEquals("S256", parameters.get("code_challenge_method"));
		assertEquals(43, parameters.get("code_challenge").length(), "SHA 256 in base64url");
		assertEquals(43, parameters.get("state").length(), "32 random bytes");

		// Sign in kept in the browser, readable on return from another site
		WritableHttpCookie cookie = response.getCookie(CognitoSessions.SIGN_IN_COOKIE);
		assertNotNull(cookie, "Should hold the sign in");
		assertTrue(cookie.isHttpOnly());
		assertTrue(cookie.isSecure());
		assertEquals("/", cookie.getPath());
		assertNull(cookie.getDomain(), "No domain, for __Host-");
		assertEquals(CognitoSessions.SIGN_IN_DURATION.getSeconds(), cookie.getMaxAge());
		assertTrue(Arrays.asList(cookie.getExtensions()).contains("SameSite=Lax"));
		assertFalse(cookie.getValue().contains(parameters.get("state")), "Must be encrypted");
		assertNull(response.getCookie(CognitoSessions.SESSION_COOKIE), "Not yet signed in");
	}

	@UsesAwsEmulatorTest
	public void signInThroughEachProvider() throws Exception {
		for (String provider : List.of("google", "facebook", "apple", "amazon", "linkedin")) {
			SignIn signIn = start("/auth/login/" + provider);
			MockHttpResponse response = callback(cognito.signInAt(signIn.location, USER), signIn.flowCookie);
			assertContinue(response, "/", true);
			String session = response.getCookie(CognitoSessions.SESSION_COOKIE).getValue();
			MockHttpResponse me = server.send(
					MockHttpServer.mockRequest("/auth/me").cookie(CognitoSessions.SESSION_COOKIE, session));
			assertEquals(HttpStatus.OK, me.getStatus(), provider);
			assertEquals(USER, mapper.readTree(me.getEntity(StandardCharsets.UTF_8)).path("username").asString(),
					provider);
		}
	}

	@UsesAwsEmulatorTest
	public void returnsToPath() {
		SignIn signIn = start("/auth/login/google?return=%2Fdashboard%3Ftab%3D2");
		MockHttpResponse response = callback(cognito.signInAt(signIn.location, USER), signIn.flowCookie);
		assertContinue(response, "/dashboard?tab=2", true);
	}

	@UsesAwsEmulatorTest
	public void onlyReturnsWithinSite() {
		for (String unsafe : List.of("https%3A%2F%2Fevil.example", "%2F%2Fevil.example", "%2F%5Cevil.example",
				"evil", "%2Fa%0D%0ASet-Cookie%3Ax")) {
			SignIn signIn = start("/auth/login/google?return=" + unsafe);
			MockHttpResponse response = callback(cognito.signInAt(signIn.location, USER), signIn.flowCookie);
			assertContinue(response, "/", true);
		}
	}

	@UsesAwsEmulatorTest
	public void unknownProvider() {
		MockHttpResponse response = server.send(MockHttpServer.mockRequest("/auth/login/github"));
		assertEquals(HttpStatus.NOT_FOUND, response.getStatus());
		assertNull(response.getCookie(CognitoSessions.SIGN_IN_COOKIE));
	}

	@UsesAwsEmulatorTest
	public void noSignInCookie() {
		SignIn signIn = start("/auth/login/google");
		MockHttpResponse response = callback(cognito.signInAt(signIn.location, USER), null);
		assertContinue(response, "/", false);
	}

	@UsesAwsEmulatorTest
	public void cookieFromAnotherSignIn() {
		// Attacker's own sign in returned to the victim's browser (login CSRF)
		SignIn attacker = start("/auth/login/google");
		SignIn victim = start("/auth/login/google");
		MockHttpResponse response = callback(cognito.signInAt(attacker.location, USER), victim.flowCookie);
		assertContinue(response, "/", false);
	}

	@UsesAwsEmulatorTest
	public void changedState() {
		SignIn signIn = start("/auth/login/google");
		String returned = cognito.signInAt(signIn.location, USER);
		String state = LocalHostedLogin.queryParameters(returned).get("state");
		MockHttpResponse response = callback(returned.replace(state, state.substring(1) + "A"), signIn.flowCookie);
		assertContinue(response, "/", false);
	}

	@UsesAwsEmulatorTest
	public void changedSignInCookie() {
		SignIn signIn = start("/auth/login/google");
		String returned = cognito.signInAt(signIn.location, USER);
		String changed = signIn.flowCookie.substring(0, signIn.flowCookie.length() - 2) + "AA";
		assertContinue(callback(returned, changed), "/", false);
	}

	@UsesAwsEmulatorTest
	public void codeUsedOnce() {
		SignIn signIn = start("/auth/login/google");
		String returned = cognito.signInAt(signIn.location, USER);
		assertContinue(callback(returned, signIn.flowCookie), "/", true);
		assertContinue(callback(returned, signIn.flowCookie), "/", false);
	}

	@UsesAwsEmulatorTest
	public void cancelledAtProvider() {
		SignIn signIn = start("/auth/login/google?return=%2Fhome");
		MockHttpResponse response = callback(CALLBACK + "?error=access_denied&state=x", signIn.flowCookie);
		assertContinue(response, "/home", false);
	}

	@UsesAwsEmulatorTest
	public void standInChecksRequest() {
		// Every successful sign in above passed the stand in's PKCE check
		SignIn signIn = start("/auth/login/google");
		assertThrows(IllegalArgumentException.class, () -> cognito.signInAt("https://elsewhere/authorize", USER));
		assertThrows(IllegalArgumentException.class,
				() -> cognito.signInAt(signIn.location.replace("S256", "plain"), USER), "PKCE must use S256");
		assertThrows(IllegalArgumentException.class, () -> cognito
				.signInAt(signIn.location.replace("identity_provider=Google", "identity_provider=GitHub"), USER));
	}

	/*
	 * ========================= Helpers ===========================
	 */

	private static class SignIn {

		private final String location;

		private final String flowCookie;

		private SignIn(String location, String flowCookie) {
			this.location = location;
			this.flowCookie = flowCookie;
		}
	}

	private static SignIn start(String path) {
		MockHttpResponse response = server.send(MockHttpServer.mockRequest(path));
		assertEquals(HttpStatus.SEE_OTHER, response.getStatus(), "Should redirect");
		return new SignIn(response.getHeader("Location").getValue(),
				response.getCookie(CognitoSessions.SIGN_IN_COOKIE).getValue());
	}

	private static MockHttpResponse callback(String returnedUrl, String flowCookie) {
		URI uri = URI.create(returnedUrl);
		MockHttpRequestBuilder request = MockHttpServer
				.mockRequest(uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()))
				.header("Sec-Fetch-Site", "cross-site");
		if (flowCookie != null) {
			request.cookie(CognitoSessions.SIGN_IN_COOKIE, flowCookie);
		}
		return server.send(request);
	}

	private static void assertContinue(MockHttpResponse response, String path, boolean isSignedIn) {
		String html = response.getEntity(StandardCharsets.UTF_8);
		assertEquals(HttpStatus.OK, response.getStatus(), html);
		assertEquals("no-store", response.getHeader("Cache-Control").getValue());
		assertEquals("no-referrer", response.getHeader("Referrer-Policy").getValue(), "Code must not leak");
		String expected = isSignedIn ? path : path + (path.contains("?") ? "&" : "?") + "signin=failed";
		assertTrue(html.contains("content=\"0;url=" + expected.replace("&", "&amp;") + "\""),
				"Should continue to " + expected + ": " + html);

		// Sign in cookie always cleared
		WritableHttpCookie flow = response.getCookie(CognitoSessions.SIGN_IN_COOKIE);
		assertNotNull(flow, "Should clear sign in cookie");
		assertEquals(0, flow.getMaxAge());

		// Session only when signed in
		WritableHttpCookie session = response.getCookie(CognitoSessions.SESSION_COOKIE);
		if (isSignedIn) {
			assertNotNull(session, "Should start session");
			assertTrue(Arrays.asList(session.getExtensions()).contains("SameSite=Strict"));
		} else {
			assertNull(session, "Should not start session");
		}
	}

}
