package net.officefloor.cloud.login;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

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
import net.officefloor.cloud.login.test.CognitoExtension;
import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.test.managedobject.ManagedObjectLoaderUtil;
import net.officefloor.compile.test.managedobject.ManagedObjectTypeBuilder;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.server.http.mock.MockHttpResponse;
import net.officefloor.server.http.mock.MockHttpServer;
import net.officefloor.web.HttpQueryParameter;
import net.officefloor.web.compile.WebCompileOfficeFloor;
import net.officefloor.web.jwt.jwks.JwksRetriever;
import net.officefloor.web.security.HttpAccess;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitectEmployer;

/**
 * Tests signing in with Cognito, and access to OfficeFloor functions, against
 * AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLoginTest {

	private static final String ADMIN = "admin-user";

	private static final String PLAIN = "plain-user";

	private static final String PASSWORD = "Local-Passw0rd!";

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

			// Cognito security
			ComposeArchitect compose = ComposeEmployer.employComposeArchitect(office, context.getOfficeSourceContext());
			HttpSecurityArchitect security = HttpSecurityArchitectEmployer.employHttpSecurityArchitect(
					context.getWebArchitect(), compose, office, context.getOfficeSourceContext());
			CognitoHttpSecurity.addCognitoSecurity("COGNITO", security, office, cognito::configure);

			// Application
			context.link(false, "/login", LoginSection.class);
			context.link(false, "/refresh", RefreshSection.class);
			context.link(false, "/logout", LogoutSection.class);
			context.link(false, "/me", MeSection.class);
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

	/*
	 * ======================= Sign in and access =========================
	 */

	@UsesAwsEmulatorTest
	public void adminAccess() {
		String token = login(ADMIN);
		assertEquals(ADMIN, get("/me", token).getEntity(StandardCharsets.UTF_8), "Should inject the user");
		get("/admin", token).assertResponse(200, "ADMIN");
	}

	@UsesAwsEmulatorTest
	public void plainUserRefusedAdmin() {
		String token = login(PLAIN);
		get("/me", token).assertResponse(200, PLAIN);
		assertEquals(HttpStatus.FORBIDDEN, get("/admin", token).getStatus(), "Should not have admin role");
	}

	@UsesAwsEmulatorTest
	public void noToken() {
		assertEquals(HttpStatus.UNAUTHORIZED, server.send(MockHttpServer.mockRequest("/me")).getStatus());
	}

	@UsesAwsEmulatorTest
	public void forgedToken() {
		String token = login(ADMIN);
		String[] parts = token.split("\\.");
		String forged = parts[0] + "." + parts[1] + "." + new StringBuilder(parts[2]).reverse();
		assertEquals(HttpStatus.UNAUTHORIZED, get("/me", forged).getStatus(), "Should refuse bad signature");
	}

	@UsesAwsEmulatorTest
	public void idTokenRefused() {
		MockHttpResponse response = server.send(MockHttpServer.mockRequest("/login?username=" + ADMIN
				+ "&password=" + PASSWORD + "&token=id"));
		String idToken = response.getEntity(StandardCharsets.UTF_8);
		assertNotEquals(HttpStatus.OK, get("/me", idToken).getStatus(), "Should refuse an ID token");
	}

	@UsesAwsEmulatorTest
	public void wrongPassword() {
		MockHttpResponse response = server
				.send(MockHttpServer.mockRequest("/login?username=" + ADMIN + "&password=Wrong-Passw0rd!"));
		assertEquals(HttpStatus.UNAUTHORIZED, response.getStatus());
		String body = response.getEntity(StandardCharsets.UTF_8);
		assertEquals(CognitoLogin.INCORRECT_LOGIN, body);
		assertFalse(body.contains("Wrong-Passw0rd!"), "Should not reveal password");
	}

	@UsesAwsEmulatorTest
	public void refreshThenLogout() {
		MockHttpResponse loggedIn = server.send(
				MockHttpServer.mockRequest("/login?username=" + PLAIN + "&password=" + PASSWORD + "&token=refresh"));
		String refreshToken = loggedIn.getEntity(StandardCharsets.UTF_8);

		// Refresh gives a working access token
		MockHttpResponse refreshed = server.send(MockHttpServer.mockRequest("/refresh?token=" + refreshToken));
		assertEquals(HttpStatus.OK, refreshed.getStatus());
		String accessToken = refreshed.getEntity(StandardCharsets.UTF_8);
		get("/me", accessToken).assertResponse(200, PLAIN);

		// Sign out stops the refresh token
		assertEquals(HttpStatus.NO_CONTENT, server.send(MockHttpServer.mockRequest("/logout").header("Authorization",
				"Bearer " + accessToken)).getStatus());
		assertEquals(HttpStatus.UNAUTHORIZED,
				server.send(MockHttpServer.mockRequest("/refresh?token=" + refreshToken)).getStatus(),
				"Refresh token should stop working after sign out");
	}

	private static String login(String username) {
		MockHttpResponse response = server
				.send(MockHttpServer.mockRequest("/login?username=" + username + "&password=" + PASSWORD));
		assertEquals(HttpStatus.OK, response.getStatus(), "Should sign in");
		String token = response.getEntity(StandardCharsets.UTF_8);
		assertTrue(token.split("\\.").length == 3, "Should be a JWT");
		return token;
	}

	private static MockHttpResponse get(String path, String token) {
		return server.send(MockHttpServer.mockRequest(path).header("Authorization", "Bearer " + token));
	}

	/*
	 * ======================= Application sections =========================
	 */

	public static class LoginSection {
		public void service(@HttpQueryParameter("username") String username,
				@HttpQueryParameter("password") String password, ServerHttpConnection connection,
				CognitoLogin login) throws Exception {
			String token = connection.getRequest().getUri().contains("token=id") ? "id"
					: connection.getRequest().getUri().contains("token=refresh") ? "refresh" : "access";
			try {
				LoginTokens tokens = login.login(username, password);
				connection.getResponse().getEntityWriter()
						.write("id".equals(token) ? tokens.getIdToken()
								: "refresh".equals(token) ? tokens.getRefreshToken() : tokens.getAccessToken());
			} catch (LoginFailedException ex) {
				connection.getResponse().setStatus(HttpStatus.UNAUTHORIZED);
				connection.getResponse().getEntityWriter().write(ex.getMessage());
			}
		}
	}

	public static class RefreshSection {
		public void service(@HttpQueryParameter("token") String refreshToken, ServerHttpConnection connection,
				CognitoLogin login) throws Exception {
			try {
				connection.getResponse().getEntityWriter().write(login.refresh(refreshToken).getAccessToken());
			} catch (LoginFailedException ex) {
				connection.getResponse().setStatus(HttpStatus.UNAUTHORIZED);
				connection.getResponse().getEntityWriter().write(ex.getMessage());
			}
		}
	}

	public static class LogoutSection {
		@HttpAccess
		public void service(ServerHttpConnection connection, CognitoLogin login) throws Exception {
			String authorization = connection.getRequest().getHeaders().getHeader("Authorization").getValue();
			login.logout(authorization.substring("Bearer ".length()));
		}
	}

	public static class MeSection {
		@HttpAccess
		public void service(CognitoClaims user, ServerHttpConnection connection) throws Exception {
			connection.getResponse().getEntityWriter().write(user.getUsername());
		}
	}

	public static class AdminSection {
		@HttpAccess(ifRole = "admin")
		public void service(ServerHttpConnection connection) throws Exception {
			connection.getResponse().getEntityWriter().write("ADMIN");
		}
	}

}
