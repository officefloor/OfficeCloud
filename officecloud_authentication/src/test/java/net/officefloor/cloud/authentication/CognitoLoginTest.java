package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.activity.compose.build.ComposeArchitect;
import net.officefloor.activity.compose.build.ComposeEmployer;
import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.authentication.test.CognitoExtension;
import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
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
import net.officefloor.web.jwt.jwks.JwksRetriever;
import net.officefloor.web.security.HttpAccess;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitectEmployer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests signing in with Cognito through the standard endpoints, and access to
 * OfficeFloor functions, against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLoginTest {

	private static final String ADMIN = "admin-user";

	private static final String PLAIN = "plain-user";

	private static final String PASSWORD = "Local-Passw0rd!";

	private static final ObjectMapper mapper = new ObjectMapper();

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).user(ADMIN, PASSWORD, "admin")
			.user(PLAIN, PASSWORD);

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
			CognitoHttpSecurity.addCognitoSecurity("COGNITO", security, office, cognito::configure);
			CognitoHttpSecurity.addLoginEndpoints("/auth", context.getWebArchitect(), office);

			// Application function needing a role
			context.link(false, "/admin", AdminSection.class);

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
		ManagedObjectLoaderUtil.validateSpecification(CognitoLoginManagedObjectSource.class,
				CognitoLoginManagedObjectSource.PROPERTY_USER_POOL_ID, "User pool",
				CognitoLoginManagedObjectSource.PROPERTY_CLIENT_ID, "App client");
	}

	@Test
	public void loginType() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(CognitoLogin.class);
		type.addDependency(CognitoLoginManagedObjectSource.Dependencies.SECRETS, Secrets.class, null);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, CognitoLoginManagedObjectSource.class,
				CognitoLoginManagedObjectSource.PROPERTY_USER_POOL_ID, "us-east-1_test",
				CognitoLoginManagedObjectSource.PROPERTY_CLIENT_ID, "client");
	}

	@Test
	public void jwksRetrieverType() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(JwksRetriever.class);
		type.addDependency(CognitoJwksRetrieverManagedObjectSource.Dependencies.COGNITO_LOGIN, CognitoLogin.class,
				null);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, CognitoJwksRetrieverManagedObjectSource.class);
	}

	@Test
	public void jwksRsaValuesMadeSigned() {
		// Modulus with top bit set (0x9a...) gains a leading zero byte; exponent does not
		String jwks = "{\"keys\":[{\"kty\":\"RSA\",\"kid\":\"k\",\"n\":\"mvxX\",\"e\":\"AQAB\"}]}";
		String fixed = new String(CognitoLogin.toSignedRsaValues(jwks.getBytes(StandardCharsets.UTF_8)),
				StandardCharsets.UTF_8);
		assertTrue(fixed.contains("\"n\":\"AJr8Vw\""), "Modulus should be made signed: " + fixed);
		assertTrue(fixed.contains("\"e\":\"AQAB\""), "Exponent should be unchanged: " + fixed);
		assertTrue(fixed.contains("\"kid\":\"k\""), "Other fields should be kept: " + fixed);
	}

	@Test
	public void awsIssuerFromUserPool() {
		assertEquals("https://cognito-idp.eu-west-2.amazonaws.com/eu-west-2_abc123",
				CognitoLogin.getAwsIssuer("eu-west-2_abc123"));
	}

	@Test
	public void cookieBasePath() {
		assertEquals("/auth", CognitoLoginEndpoints.basePath("/auth/login"));
		assertEquals("/api/auth", CognitoLoginEndpoints.basePath("/api/auth/refresh?x=1"));
		assertEquals("/", CognitoLoginEndpoints.basePath("/login"));
	}

	/*
	 * ======================= Sign in endpoints =========================
	 */

	@UsesAwsEmulatorTest
	public void loginReturnsTokensAndRefreshCookie() throws Exception {
		MockHttpResponse response = login(ADMIN, PASSWORD);
		assertEquals(HttpStatus.OK, response.getStatus());
		assertEquals("no-store", response.getHeader("Cache-Control").getValue(), "Tokens must not be cached");

		// Access and ID tokens in the body, but never the refresh token
		JsonNode body = json(response);
		assertEquals(3, body.path("accessToken").asString().split("\\.").length, "Should be a JWT");
		assertEquals(3, body.path("idToken").asString().split("\\.").length, "Should be a JWT");
		assertTrue(body.path("expiresIn").asInt() > 0, "Should give expiry");
		assertFalse(body.has("refreshToken"), "Refresh token must not be in the body");

		// Refresh token in a cookie scripts cannot read
		WritableHttpCookie cookie = response.getCookie(CognitoLoginEndpoints.REFRESH_COOKIE);
		assertNotNull(cookie, "Should set refresh cookie");
		assertFalse(cookie.getValue().isEmpty(), "Should hold refresh token");
		assertTrue(cookie.isHttpOnly(), "Must be HttpOnly");
		assertTrue(cookie.isSecure(), "Must be Secure");
		assertEquals("/auth", cookie.getPath(), "Must be limited to the sign in endpoints");
		assertTrue(Arrays.asList(cookie.getExtensions()).contains("SameSite=Strict"), "Must be SameSite=Strict");
	}

	@UsesAwsEmulatorTest
	public void meReturnsUser() throws Exception {
		String token = accessToken(ADMIN);
		MockHttpResponse response = get("/auth/me", token);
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
	public void wrongPassword() throws Exception {
		MockHttpResponse response = login(ADMIN, "Wrong-Passw0rd!");
		assertEquals(HttpStatus.UNAUTHORIZED, response.getStatus());
		String body = response.getEntity(StandardCharsets.UTF_8);
		assertEquals(CognitoLogin.INCORRECT_LOGIN, mapper.readTree(body).path("error").asString());
		assertFalse(body.contains("Wrong-Passw0rd!"), "Should not reveal password");
		assertEquals(null, response.getCookie(CognitoLoginEndpoints.REFRESH_COOKIE), "Should not set cookie");
	}

	@UsesAwsEmulatorTest
	public void badRequest() {
		assertEquals(HttpStatus.BAD_REQUEST, server.send(post("/auth/login").entity("not json")).getStatus());
		assertEquals(HttpStatus.BAD_REQUEST,
				server.send(post("/auth/login").entity("{\"username\":\"" + ADMIN + "\"}")).getStatus());
	}

	@UsesAwsEmulatorTest
	public void refreshThenLogout() throws Exception {
		MockHttpResponse loggedIn = login(PLAIN, PASSWORD);
		String refreshToken = loggedIn.getCookie(CognitoLoginEndpoints.REFRESH_COOKIE).getValue();

		// Refresh with the cookie gives a working access token
		MockHttpResponse refreshed = server
				.send(post("/auth/refresh").cookie(CognitoLoginEndpoints.REFRESH_COOKIE, refreshToken));
		assertEquals(HttpStatus.OK, refreshed.getStatus());
		String accessToken = json(refreshed).path("accessToken").asString();
		assertEquals(PLAIN, json(get("/auth/me", accessToken)).path("username").asString());

		// Sign out clears the cookie
		MockHttpResponse loggedOut = server
				.send(post("/auth/logout").header("Authorization", "Bearer " + accessToken));
		assertEquals(HttpStatus.NO_CONTENT, loggedOut.getStatus());
		assertEquals(0, loggedOut.getCookie(CognitoLoginEndpoints.REFRESH_COOKIE).getMaxAge(),
				"Should clear cookie");

		// Refresh token no longer works
		assertEquals(HttpStatus.UNAUTHORIZED, server
				.send(post("/auth/refresh").cookie(CognitoLoginEndpoints.REFRESH_COOKIE, refreshToken)).getStatus());
	}

	@UsesAwsEmulatorTest
	public void refreshWithoutCookie() {
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(post("/auth/refresh")).getStatus());
	}

	/*
	 * ======================= Access to functions =========================
	 */

	@UsesAwsEmulatorTest
	public void adminRole() throws Exception {
		get("/admin", accessToken(ADMIN)).assertResponse(200, "ADMIN");
		assertEquals(HttpStatus.FORBIDDEN, get("/admin", accessToken(PLAIN)).getStatus(),
				"Should not have admin role");
	}

	@UsesAwsEmulatorTest
	public void forgedToken() throws Exception {
		String[] parts = accessToken(ADMIN).split("\\.");
		String forged = parts[0] + "." + parts[1] + "." + new StringBuilder(parts[2]).reverse();
		assertEquals(HttpStatus.UNAUTHORIZED, get("/auth/me", forged).getStatus(), "Should refuse bad signature");
	}

	@UsesAwsEmulatorTest
	public void idTokenRefused() throws Exception {
		String idToken = json(login(ADMIN, PASSWORD)).path("idToken").asString();
		assertNotEquals(HttpStatus.OK, get("/auth/me", idToken).getStatus(), "Should refuse an ID token");
	}

	/*
	 * ======================= Helpers =========================
	 */

	private static MockHttpRequestBuilder post(String path) {
		return MockHttpServer.mockRequest(path).method(HttpMethod.POST);
	}

	private static MockHttpResponse login(String username, String password) throws Exception {
		String body = mapper.writeValueAsString(java.util.Map.of("username", username, "password", password));
		return server.send(post("/auth/login").header("Content-Type", "application/json").entity(body));
	}

	private static String accessToken(String username) throws Exception {
		MockHttpResponse response = login(username, PASSWORD);
		assertEquals(HttpStatus.OK, response.getStatus(), "Should sign in");
		return json(response).path("accessToken").asString();
	}

	private static MockHttpResponse get(String path, String token) {
		return server.send(MockHttpServer.mockRequest(path).header("Authorization", "Bearer " + token));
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
