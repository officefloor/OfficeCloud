package net.officefloor.cloud.cognito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.cloud.cognito.test.CognitoExtension;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.Seed;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;

/**
 * Tests the {@link UsersSeedType}: users to try the application with locally.
 *
 * @author Daniel Sagenschneider
 */
public class UsersSeedTypeTest {

	private static final String POOL = CognitoUserPoolDeployment.DEFAULT_USER_POOL;

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets);

	/**
	 * Context of the deployed user pool.
	 */
	private static AfterDeploymentContext context() {
		return context(Map.of());
	}

	/**
	 * Context of the deployed user pool, giving answers.
	 */
	private static AfterDeploymentContext context(Map<String, String> answers) {
		return new AfterDeploymentContext() {

			@Override
			public Optional<String> getAnswer(String name) {
				return Optional.ofNullable(answers.get(name));
			}

			@Override
			public String getSetting(String name) {
				assertEquals(CognitoUserPoolDeployment.userPoolIdSetting(POOL), name);
				return cognito.getUserPoolId();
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
		};
	}

	private static void write(Path seed, String json) throws Exception {
		Path file = UsersSeedType.seedFile(seed, POOL);
		Files.createDirectories(file.getParent());
		Files.writeString(file, json);
	}

	private static void load(Path seed) throws Exception {
		new Seed("users-" + POOL, UsersSeedType.TYPE, Map.of(UsersSeedType.USER_POOL_SETTING, POOL), null).load(seed,
				context());
	}

	/**
	 * Signs in as the application does, failing if refused.
	 */
	private static void signIn(String username, String password) {
		CognitoIdentityProviderClient client = cognito.getClient();
		String clientId = cognito.getClientId();
		String secret = client
				.describeUserPoolClient((request) -> request.userPoolId(cognito.getUserPoolId()).clientId(clientId))
				.userPoolClient().clientSecret();
		String challenge = client
				.initiateAuth((request) -> request.clientId(clientId).authFlow(AuthFlowType.USER_PASSWORD_AUTH)
						.authParameters(Map.of("USERNAME", username, "PASSWORD", password, "SECRET_HASH",
								CognitoLogin.secretHash(username, clientId, secret))))
				.challengeNameAsString();
		assertEquals(null, challenge, "Signed in at once, with no new password to set");
	}

	private static List<String> groups(String username) {
		return cognito.getClient()
				.adminListGroupsForUser((request) -> request.userPoolId(cognito.getUserPoolId()).username(username))
				.groups().stream().map((group) -> group.groupName()).toList();
	}

	@Test
	public void describedWithItsUserPool() throws Exception {
		CloudFormationTemplate template = new CloudFormationTemplate();
		CognitoUserPoolDeployment.describe(template, new CognitoUserPoolDeployment.Options(POOL));
		Seed seed = template.getSeeds().get("users-" + POOL);
		assertEquals(UsersSeedType.TYPE, seed.getType());
		assertEquals(Map.of(UsersSeedType.USER_POOL_SETTING, POOL), seed.getSettings());
	}

	@UsesAwsEmulatorTest
	public void loadsUsersReadyToSignIn(@TempDir Path seed) throws Exception {
		String alice = "alice-" + System.nanoTime(), bob = "bob-" + System.nanoTime();
		write(seed, "{ \"" + alice + "\": { \"password\": \"try-it-locally\", \"groups\": [ \"admin\" ],"
				+ " \"email\": \"alice@example.com\", \"name\": \"Alice Mary Baker\", \"phone\": \"+61400000000\" }, \"" + bob + "\": { \"password\": \"try-it-locally-too\" } }");
		load(seed);
		signIn(alice, "try-it-locally");
		signIn(bob, "try-it-locally-too");
		assertEquals(List.of("admin"), groups(alice));
		assertEquals(List.of(), groups(bob));

		// The email given, already confirmed, so codes are sent to it
		Map<String, String> attributes = new java.util.HashMap<>();
		cognito.getClient().adminGetUser((request) -> request.userPoolId(cognito.getUserPoolId()).username(alice))
				.userAttributes().forEach((attribute) -> attributes.put(attribute.name(), attribute.value()));
		assertEquals("alice@example.com", attributes.get("email"));
		assertEquals("true", attributes.get("email_verified"));

		// The name, with its first and last as a provider gives them, and phone
		assertEquals("Alice Mary Baker", attributes.get("name"));
		assertEquals("Alice Mary", attributes.get("given_name"));
		assertEquals("Baker", attributes.get("family_name"));
		assertEquals("+61400000000", attributes.get("phone_number"));

		// Loading again keeps them, as a run loads into what it just deployed
		load(seed);
		signIn(alice, "try-it-locally");
	}

	@UsesAwsEmulatorTest
	public void noSeedUsersStartsWithNone(@TempDir Path seed) throws Exception {
		load(seed);
	}

	@UsesAwsEmulatorTest
	public void groupMustBeARole(@TempDir Path seed) throws Exception {
		String carol = "carol-" + System.nanoTime();
		write(seed, "{ \"" + carol + "\": { \"password\": \"try-it-locally\", \"groups\": [ \"manager\" ] } }");
		IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> load(seed));
		assertEquals("Seed users " + POOL + ".json user " + carol
				+ " has group manager, which is not a role of the application. Its roles are [admin]",
				failure.getMessage());
	}

	@UsesAwsEmulatorTest
	public void savesThenRestoresIntoAFreshUserPool(@TempDir Path seed, @TempDir Path saved, @TempDir Path again)
			throws Exception {
		removeUsers();
		String google = "Google";
		if (cognito.getClient().listIdentityProviders((request) -> request.userPoolId(cognito.getUserPoolId()))
				.providers().stream().noneMatch((provider) -> google.equals(provider.providerName()))) {
			cognito.getClient().createIdentityProvider((request) -> request.userPoolId(cognito.getUserPoolId())
					.providerName(google).providerType("Google").providerDetails(Map.of("client_id", "id",
							"client_secret", "not-a-secret", "authorize_scopes", "openid email"))
					.attributeMapping(Map.of("email", "email", "username", "sub")));
		}
		write(seed, "{ \"alice\": { \"password\": \"try-it-locally\", \"groups\": [ \"admin\" ],"
				+ " \"email\": \"alice@example.com\" }, \"bob\": { \"password\": \"try-it-locally-too\" } }");
		load(seed);
		Map<String, Object> settings = Map.of(UsersSeedType.USER_POOL_SETTING, POOL);
		UsersSeedType type = new UsersSeedType();
		type.save(settings, saved, context());
		String file = Files.readString(UsersSeedType.seedFile(saved, POOL));
		assertFalse(file.contains("try-it-locally"), "Never a password");
		assertEquals(List.of(new UsersSeedType.User("alice", null, List.of("admin"), "alice@example.com"),
				new UsersSeedType.User("bob", null, List.of(), null)),
				UsersSeedType.readSaved(UsersSeedType.seedFile(saved, POOL)));

		// Restored into a user pool with none, the password given again
		removeUsers();
		type.restore(settings, saved, context(Map.of(UsersSeedType.passwordAnswer(POOL, "alice"), "given-again-now")));
		signIn("alice", "given-again-now");
		assertEquals(List.of("admin"), groups("alice"));
		assertEquals("FORCE_CHANGE_PASSWORD", cognito.getClient()
				.adminGetUser((request) -> request.userPoolId(cognito.getUserPoolId()).username("bob"))
				.userStatusAsString(), "No password given, so sets a new one");
		type.save(settings, again, context());
		assertEquals(file, Files.readString(UsersSeedType.seedFile(again, POOL)), "Saved again the same");

		// One signing in through Google is linked to the person there again
		Path provider = saved.resolve("provider");
		Path providerFile = UsersSeedType.seedFile(provider, POOL);
		Files.createDirectories(providerFile.getParent());
		Files.writeString(providerFile, "{ \"google_1234\": { \"groups\": [ \"admin\" ],"
				+ " \"email\": \"gina@example.com\", \"emailVerified\": false, \"name\": \"Gina Green\","
				+ " \"phone\": \"+61400000001\", \"provider\": { \"name\": \"Google\", \"id\": \"1234\" } } }");
		removeUsers();
		type.restore(settings, provider, context());
		Path linked = saved.resolve("linked");
		type.save(settings, linked, context());
		assertEquals(UsersSeedType.readSaved(providerFile), UsersSeedType.readSaved(UsersSeedType.seedFile(linked, POOL)));
		removeUsers();
	}

	@UsesAwsEmulatorTest
	public void savesNothingOfAUserPoolWithNone(@TempDir Path saved) throws Exception {
		removeUsers();
		new UsersSeedType().save(Map.of(UsersSeedType.USER_POOL_SETTING, POOL), saved, context());
		assertFalse(Files.exists(UsersSeedType.seedFile(saved, POOL)));
	}

	/**
	 * Removes every user, as the tests share the user pool.
	 */
	private static void removeUsers() {
		String poolId = cognito.getUserPoolId();
		for (var user : cognito.getClient().listUsersPaginator((request) -> request.userPoolId(poolId)).users()) {
			cognito.getClient().adminDeleteUser((request) -> request.userPoolId(poolId).username(user.username()));
		}
	}

	@Test
	public void refusesWhatIsNotItsFormat(@TempDir Path seed) throws Exception {
		Path file = UsersSeedType.seedFile(seed, POOL);
		Files.createDirectories(file.getParent());
		for (String[] check : new String[][] { { "[]", "must be an object of each user name" },
				{ "{\"a b\":{\"password\":\"try-it-locally\"}}", "user name a b: Use letters, digits and symbols" },
				{ "{\"alice\":\"try-it-locally\"}", "user alice must be an object of its password and groups" },
				{ "{\"alice\":{}}", "user alice needs its password, as text" },
				{ "{\"alice\":{\"password\":\"short-secret\",\"age\":\"1\"}}",
						"has age, but only password, groups, email, name and phone" },
				{ "{\"alice\":{\"password\":\"short-secret\",\"phone\":\"0400 000 000\"}}", "phone must be + then the country code" },
				{ "{\"alice\":{\"password\":\"short-secret\",\"name\":\" \"}}", "name must be their full name" },
				{ "{\"alice\":{\"password\":\"short-secret\",\"email\":\"a@b\"}}", "user alice email must be an email address" },
				{ "{\"alice\":{\"password\":\"groups\",\"groups\":[]}}", "user alice password: Use at least 12 characters" },
				{ "{\"alice\":{\"password\":\"try-it-locally\",\"groups\":\"admin\"}}", "groups must be a list of text" },
				{ "{", "is not JSON" } }) {
			Files.writeString(file, check[0]);
			IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
					() -> UsersSeedType.read(file), check[0]);
			assertTrue(failure.getMessage().contains(check[1]), failure.getMessage());
			assertFalse(failure.getMessage().contains("try-it-locally"), "Never says a password");
			assertFalse(failure.getMessage().contains("short-secret"), "Never says a password");
		}
	}

}
