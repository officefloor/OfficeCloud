package net.officefloor.cloud.cognito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.awsemulator.lambda.LocalFunctionUrl;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.LocalStandInType;
import net.officefloor.cloud.cognito.test.CognitoExtension;
import net.officefloor.cloud.cognito.test.CognitoLocalSignIn;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExplicitAuthFlowsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolClientType;

/**
 * Tests {@link CognitoLocalSignIn}, standing in for Cognito's hosted sign in
 * and the provider while the application runs locally: its page of the seed
 * users, served on the application's origin, and its token endpoint, which the
 * application's own {@link CognitoHostedLoginImpl} exchanges the code at, as
 * it does with Cognito.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLocalSignInTest {

	private static final String USER = "local-user";

	private static final String VISITOR = "visitor";

	private static final String PASSWORD = "Local-Passw0rd!";

	private static final String CALLBACK = "https://app.example.com/api/auth/callback";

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
			.callbackUrl(CALLBACK).signInProvider(new TestProviderSignIn());

	private static HttpRequest seed(String path, String origin, String username, String password) {
		return HttpRequest.newBuilder(URI.create(origin + path)).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(
						"{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
				.build();
	}

	/**
	 * An application signing in only through providers has no password sign in,
	 * so its app client refuses the password the stand in signs in with. Run
	 * locally, the stand in allows it on the emulator's app client, keeping every
	 * other setting.
	 */
	@UsesAwsEmulatorTest
	public void allowsPasswordFlowLocally() {
		try (CognitoIdentityProviderClient client = emulator.configure(CognitoIdentityProviderClient.builder())
				.build()) {
			String poolId = cognito.getUserPoolId();
			String clientId = cognito.getClientId();
			UserPoolClientType before = client
					.describeUserPoolClient((request) -> request.userPoolId(poolId).clientId(clientId))
					.userPoolClient();

			// As made with only providers, so without the password flow
			client.updateUserPoolClient((request) -> request.userPoolId(poolId).clientId(clientId)
					.clientName(before.clientName()).explicitAuthFlows(ExplicitAuthFlowsType.ALLOW_REFRESH_TOKEN_AUTH)
					.supportedIdentityProviders(before.supportedIdentityProviders())
					.callbackURLs(before.callbackURLs()).allowedOAuthFlows(before.allowedOAuthFlows())
					.allowedOAuthScopes(before.allowedOAuthScopes())
					.allowedOAuthFlowsUserPoolClient(before.allowedOAuthFlowsUserPoolClient()));

			CognitoLocalSignIn.allowPasswordFlow(client, poolId, clientId);
			UserPoolClientType after = client
					.describeUserPoolClient((request) -> request.userPoolId(poolId).clientId(clientId))
					.userPoolClient();
			assertTrue(after.explicitAuthFlows().contains(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH),
					"Password flow allowed: " + after.explicitAuthFlows());
			assertTrue(after.explicitAuthFlows().contains(ExplicitAuthFlowsType.ALLOW_REFRESH_TOKEN_AUTH),
					"Refresh kept: " + after.explicitAuthFlows());
			assertEquals(before.supportedIdentityProviders(), after.supportedIdentityProviders());
			assertEquals(before.callbackURLs(), after.callbackURLs());
			assertEquals(before.allowedOAuthFlows(), after.allowedOAuthFlows());
			assertEquals(before.allowedOAuthScopes(), after.allowedOAuthScopes());

			// Allowed once, so a second start changes nothing
			CognitoLocalSignIn.allowPasswordFlow(client, poolId, clientId);
			assertEquals(after.explicitAuthFlows(), client
					.describeUserPoolClient((request) -> request.userPoolId(poolId).clientId(clientId))
					.userPoolClient().explicitAuthFlows());
		}
	}

	@UsesAwsEmulatorTest
	public void signsInAsSeedUser(@TempDir Path seed) throws Exception {
		Files.createDirectories(seed.resolve("users"));
		Files.writeString(seed.resolve("users").resolve(CognitoUserPoolDeployment.DEFAULT_USER_POOL + ".json"),
				"{\"" + USER + "\":{\"password\":\"" + PASSWORD + "\",\"groups\":[]},\"" + VISITOR
						+ "\":{\"password\":\"" + PASSWORD + "\",\"groups\":[\"staff\",\"admin\"]}}");
		TestProviderSignIn provider = new TestProviderSignIn();
		String[] origin = new String[1];
		AfterDeploymentContext context = new AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				if (FrontDoor.ORIGIN_SETTING.equals(name)) {
					return origin[0];
				}
				if (CognitoUserPoolDeployment.userPoolIdSetting(CognitoUserPoolDeployment.DEFAULT_USER_POOL)
						.equals(name)) {
					return cognito.getUserPoolId();
				}
				assertEquals(CognitoUserPoolDeployment.clientIdSetting(CognitoUserPoolDeployment.DEFAULT_USER_POOL),
						name);
				return cognito.getClientId();
			}

			@Override
			public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
				return emulator.configure(builder);
			}

			@Override
			public Optional<URI> getEndpoint() {
				return Optional.of(emulator.getEndpoint());
			}

			@Override
			public String readSecret(String name) {
				throw new UnsupportedOperationException();
			}

			@Override
			public void writeSecret(String name, String value) {
				throw new UnsupportedOperationException();
			}

			@Override
			public Optional<String> getAnswer(String name) {
				return Optional.empty();
			}

			@Override
			public void progress(String message) {
			}
		};

		// Served on the application's origin, as the local run does
		java.util.concurrent.atomic.AtomicReference<LocalStandInType.Started> standIn = new java.util.concurrent.atomic.AtomicReference<>();
		LocalFunctionUrl.Configuration configuration = new LocalFunctionUrl.Configuration(
				(event) -> "{\"statusCode\":404}").port(0);
		configuration.route(CognitoLocalSignIn.PATH, (exchange) -> standIn.get().getRoutes()
				.get(CognitoLocalSignIn.PATH).handle(exchange));
		try (LocalFunctionUrl url = new LocalFunctionUrl(configuration)) {
			origin[0] = url.getUrl().toString().replaceAll("/$", "");
			Map<String, Object> settings = Map.of(CognitoLocalSignIn.USER_POOL,
					CognitoUserPoolDeployment.DEFAULT_USER_POOL, CognitoLocalSignIn.CALLBACK_URL, CALLBACK,
					CognitoLocalSignIn.PROVIDERS,
					List.of(Map.of("Name", provider.getName(), "Id", provider.getId(), "Label", provider.getLabel(),
							CognitoLocalSignIn.ATTRIBUTES, List.of("email", "name", "given_name", "family_name"))));
			standIn.set(new CognitoLocalSignIn().start(settings, seed, context));
			try {
				String domainUrl = CognitoLocalSignIn.domainUrl(origin[0]);
				assertEquals(Map.of(CognitoLoginManagedObjectSource.LOCAL_SIGN_IN_VARIABLE, domainUrl),
						standIn.get().getEnvironment());

				// The application's own sign in, pointed at the stand in
				CognitoHostedLoginImpl login = new CognitoHostedLoginImpl(new CognitoHostedLogin.Details(domainUrl,
						cognito.getClientId(), CALLBACK, url.getSslContext()));
				cognito.getClient().adminUpdateUserAttributes((request) -> request.userPoolId(cognito.getUserPoolId())
						.username(USER).userAttributes((email) -> email.name("email").value("kept@example.com")));
				String verifier = "local-verifier-of-enough-length-for-pkce-0123456789";
				String authorize = login.authorizeUrl(provider.getName(), "state-1",
						CognitoSessions.codeChallenge(verifier));
				assertTrue(authorize.startsWith(domainUrl + "/oauth2/authorize?"), authorize);

				// The page lists the seed users, saying it stands in for the provider
				HttpClient client = HttpClient.newBuilder().sslContext(url.getSslContext()).build();
				HttpResponse<String> page = client.send(HttpRequest.newBuilder(URI.create(authorize)).GET().build(),
						HttpResponse.BodyHandlers.ofString());
				assertEquals(200, page.statusCode(), page.body());
				assertTrue(page.body().contains("This page stands in for " + provider.getLabel()), page.body());
				assertTrue(page.body().contains("data-name=\"" + USER + "\" data-roles=\"\""), page.body());
				assertTrue(page.body().contains("data-name=\"" + VISITOR + "\" data-roles=\"staff, admin\""), page.body());

				// The administrator is chosen to start with, though not the first
				assertTrue(page.body().contains("Continue as " + VISITOR), page.body());

				// Choosing the user returns to the application with a code
				String form = "username=" + URLEncoder.encode(USER, StandardCharsets.UTF_8) + "&authorize="
						+ URLEncoder.encode(authorize, StandardCharsets.UTF_8);
				HttpResponse<String> chosen = client.send(
						HttpRequest.newBuilder(URI.create(authorize)).header("Content-Type",
								"application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form))
								.build(),
						HttpResponse.BodyHandlers.ofString());
				assertEquals(303, chosen.statusCode());
				String location = chosen.headers().firstValue("Location").orElseThrow();
				assertTrue(location.startsWith(CALLBACK + "?code="), location);
				assertTrue(location.endsWith("&state=state-1"), location);
				String code = java.net.URLDecoder.decode(location.substring((CALLBACK + "?code=").length(),
						location.indexOf("&state=")), StandardCharsets.UTF_8);

				// Exchanged for the user's tokens, as at Cognito
				String clientSecret = cognito.getClient()
						.describeUserPoolClient((request) -> request.userPoolId(cognito.getUserPoolId())
								.clientId(cognito.getClientId()))
						.userPoolClient().clientSecret();
				LoginTokens tokens = login.exchange(code, verifier, clientSecret);
				assertNotNull(tokens.getIdToken());
				assertNotNull(tokens.getRefreshToken());

				// With what the provider gives of a person, made up only when the
				// user has none
				String person = new String(java.util.Base64.getUrlDecoder().decode(tokens.getIdToken().split("\\.")[1]),
						StandardCharsets.UTF_8);
				assertTrue(person.contains("\"kept@example.com\""), "Its own email");
				assertTrue(person.contains("\"Local-user Example\""), "Made up name");
				assertTrue(person.contains("\"Local-user\""), "Made up first name");

				// A code is used once only
				assertThrows(LoginFailedException.class, () -> login.exchange(code, verifier, clientSecret));

				// One not in the user pool, as when served as deployed with no seed
				// data, is made as Cognito makes a person signing in through a
				// provider, named by it
				String visiting = login.authorizeUrl(provider.getName(), "state-2",
						CognitoSessions.codeChallenge(verifier));
				assertVisitorSignsIn(client, login, visiting, verifier, clientSecret);
				String made = provider.getName() + "_" + VISITOR;
				// Its user names are not case sensitive, as on AWS
				assertEquals(made.toLowerCase(), cognito.getClient()
						.adminGetUser((request) -> request.userPoolId(cognito.getUserPoolId()).username(made))
						.username().toLowerCase());

				// Served again, as by the next release, the person made before still
				// signs in, though it no longer knows the password it gave them
				standIn.get().close();
				standIn.set(new CognitoLocalSignIn().start(settings, seed, context));
				assertVisitorSignsIn(client, login, visiting, verifier, clientSecret);

				// A tool signs in a seed user by their password, sent on through the
				// application's own sign in, then signed in at the stand in at once
				HttpResponse<String> refused = client.send(seed(CognitoLocalSignIn.SEED_PATH, origin[0], USER,
						"not-the-password"), HttpResponse.BodyHandlers.ofString());
				assertEquals(401, refused.statusCode());
				assertTrue(refused.headers().allValues("Set-Cookie").isEmpty());
				HttpResponse<String> seeded = client.send(seed(CognitoLocalSignIn.SEED_PATH, origin[0], USER, PASSWORD),
						HttpResponse.BodyHandlers.ofString());
				assertEquals(303, seeded.statusCode(), seeded.body());
				assertEquals("/api/auth/login/" + provider.getId(), seeded.headers().firstValue("Location").orElseThrow());
				String seedCookie = seeded.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
				String seeding = login.authorizeUrl(provider.getName(), "state-3", CognitoSessions.codeChallenge(verifier));
				HttpResponse<String> signedIn = client.send(HttpRequest.newBuilder(URI.create(seeding))
						.header("Cookie", seedCookie).GET().build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(303, signedIn.statusCode(), signedIn.body());
				String seededAt = signedIn.headers().firstValue("Location").orElseThrow();
				assertTrue(seededAt.startsWith(CALLBACK + "?code="), seededAt);
				assertTrue(seededAt.endsWith("&state=state-3"), seededAt);
				assertTrue(signedIn.headers().firstValue("Set-Cookie").orElseThrow().contains("Max-Age=0"));
				String seededCode = java.net.URLDecoder.decode(seededAt.substring((CALLBACK + "?code=").length(),
						seededAt.indexOf("&state=")), StandardCharsets.UTF_8);
				assertNotNull(login.exchange(seededCode, verifier, clientSecret).getIdToken());

				// Used once, so the page is shown again
				HttpResponse<String> again = client.send(HttpRequest.newBuilder(URI.create(seeding))
						.header("Cookie", seedCookie).GET().build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(200, again.statusCode());
				assertTrue(again.body().contains("Continue as " + VISITOR), again.body());
			} finally {
				standIn.get().close();
			}
		}
	}

	/**
	 * Signs in the {@link #VISITOR}, who is not in the user pool as itself.
	 */
	private static void assertVisitorSignsIn(HttpClient client, CognitoHostedLoginImpl login, String authorize,
			String verifier, String clientSecret) throws Exception {
		HttpResponse<String> visited = client.send(
				HttpRequest.newBuilder(URI.create(authorize)).header("Content-Type", "application/x-www-form-urlencoded")
						.POST(HttpRequest.BodyPublishers.ofString("username=" + VISITOR + "&authorize="
								+ URLEncoder.encode(authorize, StandardCharsets.UTF_8)))
						.build(),
				HttpResponse.BodyHandlers.ofString());
		assertEquals(303, visited.statusCode(), visited.body());
		String at = visited.headers().firstValue("Location").orElseThrow();
		String code = java.net.URLDecoder.decode(
				at.substring((CALLBACK + "?code=").length(), at.indexOf("&state=")), StandardCharsets.UTF_8);
		assertNotNull(login.exchange(code, verifier, clientSecret).getIdToken());
	}

}
