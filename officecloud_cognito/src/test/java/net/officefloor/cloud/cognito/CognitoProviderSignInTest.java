package net.officefloor.cloud.cognito;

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
import net.officefloor.cloud.cognito.provider.SignInProvider;
import net.officefloor.cloud.cognito.test.CognitoExtension;
import net.officefloor.cloud.cognito.test.LocalHostedLogin;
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
 * Tests signing in through a provider, here one only of the tests, against AWS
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
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension().adjust(DynamoDbExtension.TABLE_TYPE,
			DynamoDbExtension.capacity(DynamoDbExtension.TEST_CAPACITY_UNITS, DynamoDbExtension.TEST_CAPACITY_UNITS));

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).user(USER, PASSWORD)
			.callbackUrl(CALLBACK).signInProvider(new TestProviderSignIn(), new SignInProviderTest.SocialSignIn());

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
	@SuppressWarnings("unchecked")
	public void standsInLocally() {
		net.officefloor.cloud.cloudformation.LocalStandIn standIn = emulator.getDeployment().getTemplate()
				.getLocalStandIns().get(net.officefloor.cloud.cognito.test.CognitoLocalSignIn.TYPE);
		assertNotNull(standIn, "Running locally signs in through the page of seed users");
		assertEquals("https://app.example.com/auth/callback", standIn.getSettings().get("CallbackUrl"));
		assertEquals("admin", standIn.getSettings().get("AdminRole"), "Chosen to start with");
		List<Map<String, Object>> providers = (List<Map<String, Object>>) standIn.getSettings().get("Providers");
		assertEquals(List.of("Social", "Test Provider"),
				providers.stream().map((provider) -> provider.get("Label")).toList());
	}

	@UsesAwsEmulatorTest
	public void waysToMakeAnAdministrator() {
		Map<String, net.officefloor.cloud.cloudformation.AdministratorWay> ways = emulator.getDeployment()
				.getTemplate().getAdministratorWays();
		for (SignInProvider provider : List.of(new TestProviderSignIn(), new SignInProviderTest.SocialSignIn())) {
			net.officefloor.cloud.cloudformation.AdministratorWay way = ways.get(provider.getId());
			assertNotNull(way, provider.getId());
			assertEquals(provider.getLabel(), way.getLabel());
			assertEquals("/auth/login/" + provider.getId(), way.getSignInPath(), "Signed in in the web window");
			assertEquals(CognitoUsersDeployment.TYPE, way.getWork());
			assertEquals(Map.of(CognitoUsersDeployment.MODE, CognitoUsersDeployment.MODE_SIGNED_IN), way.getSettings());
		}
		assertEquals(2, ways.size(), "No password, as only the tests' stand in signs in by one");
	}

	@UsesAwsEmulatorTest
	public void providersInUserPool() {
		for (SignInProvider provider : List.of(new TestProviderSignIn(), new SignInProviderTest.SocialSignIn())) {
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
		assertEquals(Set.of("openid", "email", "profile", "phone"), Set.copyOf(client.allowedOAuthScopes()));
		assertEquals(List.of(CALLBACK), client.callbackURLs());
		assertEquals(Set.of("TestProvider", "Social"),
				Set.copyOf(client.supportedIdentityProviders()));
	}

	/*
	 * ========================= Sign in flow ===========================
	 */

	@UsesAwsEmulatorTest
	public void redirectsToCognito() {
		MockHttpResponse response = server.send(MockHttpServer.mockRequest("/auth/login/" + TestProviderSignIn.ID));
		assertEquals(HttpStatus.SEE_OTHER, response.getStatus());
		assertEquals("no-store", response.getHeader("Cache-Control").getValue());

		// Sent to Cognito, naming the provider, with state and PKCE
		String location = response.getHeader("Location").getValue();
		assertTrue(location.startsWith(LocalHostedLogin.AUTHORIZE_ENDPOINT + "?"), location);
		Map<String, String> parameters = LocalHostedLogin.queryParameters(location);
		assertEquals("code", parameters.get("response_type"));
		assertEquals("TestProvider", parameters.get("identity_provider"));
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
		for (String provider : List.of(TestProviderSignIn.ID, "social")) {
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

	/**
	 * What the provider gave of the person reaches the application, each left out
	 * when not known.
	 */
	@UsesAwsEmulatorTest
	public void givesThePersonsDetails() throws Exception {
		tools.jackson.databind.JsonNode unknown = me();
		for (String name : List.of("email", "emailVerified", "name", "givenName", "familyName", "phone")) {
			assertTrue(unknown.path(name).isMissingNode(), name);
		}
		Map<String, String> known = Map.of("email", "sam@example.com", "name", "Sam de Silva", "given_name", "Sam",
				"family_name", "de Silva", "phone_number", "+61400000000");
		cognito.getClient().adminUpdateUserAttributes((request) -> request.userPoolId(cognito.getUserPoolId())
				.username(USER).userAttributes(known.entrySet().stream()
						.map((entry) -> software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType
								.builder().name(entry.getKey()).value(entry.getValue()).build())
						.toList()));
		try {
			tools.jackson.databind.JsonNode me = me();
			assertEquals("sam@example.com", me.path("email").asString());
			assertEquals(false, me.path("emailVerified").asBoolean(true), "Only said by the provider");
			assertEquals("Sam de Silva", me.path("name").asString());
			assertEquals("Sam", me.path("givenName").asString());
			assertEquals("de Silva", me.path("familyName").asString());
			assertEquals("+61400000000", me.path("phone").asString());
		} finally {
			cognito.getClient().adminDeleteUserAttributes((request) -> request.userPoolId(cognito.getUserPoolId())
					.username(USER).userAttributeNames(known.keySet()));
		}
	}

	private static tools.jackson.databind.JsonNode me() throws Exception {
		SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID);
		MockHttpResponse response = callback(cognito.signInAt(signIn.location, USER), signIn.flowCookie);
		MockHttpResponse me = server.send(MockHttpServer.mockRequest("/auth/me").cookie(CognitoSessions.SESSION_COOKIE,
				response.getCookie(CognitoSessions.SESSION_COOKIE).getValue()));
		assertEquals(HttpStatus.OK, me.getStatus());
		return mapper.readTree(me.getEntity(StandardCharsets.UTF_8));
	}

	@UsesAwsEmulatorTest
	public void signInPageNamesProvider() throws Exception {
		com.sun.net.httpserver.HttpServer page = com.sun.net.httpserver.HttpServer
				.create(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
		page.createContext("/authorize", cognito.getSignInPage());
		page.start();
		try {
			java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
			String address = "http://127.0.0.1:" + page.getAddress().getPort() + "/authorize?identity_provider=";
			java.net.http.HttpResponse<String> named = client.send(
					java.net.http.HttpRequest.newBuilder(java.net.URI.create(address + "TestProvider")).build(),
					java.net.http.HttpResponse.BodyHandlers.ofString());
			assertEquals(200, named.statusCode());
			assertTrue(named.body().contains("<h1>Sign in with Test Provider</h1>"), named.body());
			assertTrue(named.body().contains("Continue as " + USER), "Offers each test user");
			assertTrue(named.body().contains("This page stands in for Test Provider while the application is tried on"
					+ " this computer. Once released, people sign in with Test Provider itself."), named.body());
			java.net.http.HttpResponse<String> unknown = client.send(
					java.net.http.HttpRequest.newBuilder(java.net.URI.create(address + "GitHub")).build(),
					java.net.http.HttpResponse.BodyHandlers.ofString());
			assertEquals(400, unknown.statusCode(), "Only the application's providers");
		} finally {
			page.stop(0);
		}
	}

	@UsesAwsEmulatorTest
	public void returnsToPath() {
		SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID + "?return=%2Fdashboard%3Ftab%3D2");
		MockHttpResponse response = callback(cognito.signInAt(signIn.location, USER), signIn.flowCookie);
		assertContinue(response, "/dashboard?tab=2", true);
	}

	@UsesAwsEmulatorTest
	public void onlyReturnsWithinSite() {
		for (String unsafe : List.of("https%3A%2F%2Fevil.example", "%2F%2Fevil.example", "%2F%5Cevil.example",
				"evil", "%2Fa%0D%0ASet-Cookie%3Ax")) {
			SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID + "?return=" + unsafe);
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
		SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID);
		MockHttpResponse response = callback(cognito.signInAt(signIn.location, USER), null);
		assertContinue(response, "/", false);
	}

	@UsesAwsEmulatorTest
	public void cookieFromAnotherSignIn() {
		// Attacker's own sign in returned to the victim's browser (login CSRF)
		SignIn attacker = start("/auth/login/" + TestProviderSignIn.ID);
		SignIn victim = start("/auth/login/" + TestProviderSignIn.ID);
		MockHttpResponse response = callback(cognito.signInAt(attacker.location, USER), victim.flowCookie);
		assertContinue(response, "/", false);
	}

	@UsesAwsEmulatorTest
	public void changedState() {
		SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID);
		String returned = cognito.signInAt(signIn.location, USER);
		String state = LocalHostedLogin.queryParameters(returned).get("state");
		MockHttpResponse response = callback(returned.replace(state, state.substring(1) + "A"), signIn.flowCookie);
		assertContinue(response, "/", false);
	}

	@UsesAwsEmulatorTest
	public void changedSignInCookie() {
		SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID);
		String returned = cognito.signInAt(signIn.location, USER);
		String changed = signIn.flowCookie.substring(0, signIn.flowCookie.length() - 2) + "AA";
		assertContinue(callback(returned, changed), "/", false);
	}

	@UsesAwsEmulatorTest
	public void codeUsedOnce() {
		SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID);
		String returned = cognito.signInAt(signIn.location, USER);
		assertContinue(callback(returned, signIn.flowCookie), "/", true);
		assertContinue(callback(returned, signIn.flowCookie), "/", false);
	}

	@UsesAwsEmulatorTest
	public void cancelledAtProvider() {
		SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID + "?return=%2Fhome");
		MockHttpResponse response = callback(CALLBACK + "?error=access_denied&state=x", signIn.flowCookie);
		assertContinue(response, "/home", false);
	}

	@UsesAwsEmulatorTest
	public void standInChecksRequest() {
		// Every successful sign in above passed the stand in's PKCE check
		SignIn signIn = start("/auth/login/" + TestProviderSignIn.ID);
		assertThrows(IllegalArgumentException.class, () -> cognito.signInAt("https://elsewhere/authorize", USER));
		assertThrows(IllegalArgumentException.class,
				() -> cognito.signInAt(signIn.location.replace("S256", "plain"), USER), "PKCE must use S256");
		assertThrows(IllegalArgumentException.class, () -> cognito
				.signInAt(signIn.location.replace("identity_provider=TestProvider", "identity_provider=GitHub"), USER));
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
