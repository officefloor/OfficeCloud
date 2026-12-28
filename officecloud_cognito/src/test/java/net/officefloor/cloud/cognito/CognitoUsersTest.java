package net.officefloor.cloud.cognito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.cognito.test.CognitoExtension;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.cloudformation.AfterDeploymentAsk;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;

/**
 * Tests {@link CognitoUsersDeployment} making the first administrator on
 * deploy, and adding users after, with no email.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoUsersTest {

	private static final String PASSWORD = "First-admin-passw0rd";

	private static final String OTHER_PASSWORD = "Another-passw0rd-here";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets);

	private final CognitoUsersDeployment users = new CognitoUsersDeployment();

	/**
	 * Settings as described with the user pool.
	 */
	private static Map<String, Object> settings(boolean isUserMode) {
		Map<String, Object> settings = new HashMap<>(Map.of(CognitoUsersDeployment.USER_POOL,
				CognitoUserPoolDeployment.DEFAULT_USER_POOL, CognitoUsersDeployment.ADMIN_ROLE, "admin",
				CognitoUsersDeployment.MINIMUM_PASSWORD_LENGTH, CognitoUserPoolSettings.MINIMUM_PASSWORD_LENGTH));
		if (isUserMode) {
			settings.put(CognitoUsersDeployment.MODE, CognitoUsersDeployment.MODE_USER);
		}
		return settings;
	}

	/**
	 * Context of the deployed user pool, with the person's answers.
	 */
	private static AfterDeploymentContext context(Map<String, String> answers, List<String> progress) {
		return new AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				assertEquals(CognitoUserPoolDeployment.userPoolIdSetting(CognitoUserPoolDeployment.DEFAULT_USER_POOL),
						name);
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

			@Override
			public Optional<String> getAnswer(String name) {
				return Optional.ofNullable(answers.get(name));
			}

			@Override
			public void progress(String message) {
				progress.add(message);
			}
		};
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
		client.initiateAuth((request) -> request.clientId(clientId).authFlow(AuthFlowType.USER_PASSWORD_AUTH)
				.authParameters(Map.of("USERNAME", username, "PASSWORD", password, "SECRET_HASH",
						CognitoLogin.secretHash(username, clientId, secret))));
	}

	private static boolean isAdministrator(String username) {
		return cognito.getClient()
				.adminListGroupsForUser((request) -> request.userPoolId(cognito.getUserPoolId()).username(username))
				.groups().stream().anyMatch((group) -> group.groupName().equals("admin"));
	}

	/**
	 * Starts with no administrator, as a new deployment does.
	 */
	private static void noAdministrator() {
		CognitoIdentityProviderClient client = cognito.getClient();
		client.listUsersInGroup((request) -> request.userPoolId(cognito.getUserPoolId()).groupName("admin")).users()
				.forEach((user) -> client.adminRemoveUserFromGroup((request) -> request
						.userPoolId(cognito.getUserPoolId()).username(user.username()).groupName("admin")));
	}

	@UsesAwsEmulatorTest
	public void firstAdministratorOnDeploy() throws Exception {
		noAdministrator();
		String username = "owner-" + System.nanoTime();

		// No administrator, so asks, checking the password before deploying
		List<AfterDeploymentAsk> asks = this.users.getAsks(settings(false), context(Map.of(), List.of()));
		assertEquals(List.of(CognitoUsersDeployment.ADMINISTRATOR_USERNAME, CognitoUsersDeployment.ADMINISTRATOR_PASSWORD),
				asks.stream().map(AfterDeploymentAsk::getName).toList());
		assertEquals(CognitoUsersDeployment.DEFAULT_ADMINISTRATOR, asks.get(0).getDefaultAnswer());
		assertFalse(asks.get(0).isSecret());
		AfterDeploymentAsk password = asks.get(1);
		assertTrue(password.isSecret(), "Never shown");
		assertEquals("OFFICECLOUD_ADMINISTRATOR_PASSWORD", password.getVariable());
		assertEquals("Use at least 12 characters", password.check("too-short"));
		assertEquals(null, password.check(PASSWORD));
		assertEquals("Use letters, digits and symbols, with no spaces", asks.get(0).check("has space"));

		// Not yet deployed also asks
		assertEquals(2, this.users.getAsks(settings(false), null).size());

		// Made with no email, and signs in with the password given
		List<String> progress = new java.util.ArrayList<>();
		this.users.run(settings(false), context(Map.of(CognitoUsersDeployment.ADMINISTRATOR_USERNAME, username,
				CognitoUsersDeployment.ADMINISTRATOR_PASSWORD, PASSWORD), progress));
		signIn(username, PASSWORD);
		assertTrue(isAdministrator(username));
		assertEquals(List.of("Created the first administrator " + username), progress);
		assertFalse(String.join("", progress).contains(PASSWORD), "Password never told");

		// Deploying again asks nothing
		assertEquals(List.of(), this.users.getAsks(settings(false), context(Map.of(), List.of())));

		// Nor changes the password, even if one is given
		this.users.run(settings(false), context(Map.of(CognitoUsersDeployment.ADMINISTRATOR_USERNAME, username,
				CognitoUsersDeployment.ADMINISTRATOR_PASSWORD, OTHER_PASSWORD), new java.util.ArrayList<>()));
		signIn(username, PASSWORD);
		assertThrows(NotAuthorizedException.class, () -> signIn(username, OTHER_PASSWORD));

		// Nothing given, nothing made
		this.users.run(settings(false), context(Map.of(), new java.util.ArrayList<>()));
	}

	private static Map<String, Object> mode(String mode) {
		Map<String, Object> settings = settings(false);
		if (mode != null) {
			settings.put(CognitoUsersDeployment.MODE, mode);
		}
		return settings;
	}

	@UsesAwsEmulatorTest
	public void knowsWhenAnAdministratorIsNeeded() throws Exception {
		noAdministrator();
		assertTrue(this.users.isAdministratorNeeded(settings(false), context(Map.of(), List.of())));

		// With no password sign in, none is asked for as it deploys, though one is needed
		Map<String, Object> noPassword = mode(null);
		noPassword.put(CognitoUsersDeployment.PASSWORD_ADMINISTRATOR, false);
		assertEquals(List.of(), this.users.getAsks(noPassword, context(Map.of(), List.of())));
		this.users.run(noPassword, context(Map.of(CognitoUsersDeployment.ADMINISTRATOR_PASSWORD, PASSWORD),
				new java.util.ArrayList<>()));
		assertTrue(this.users.isAdministratorNeeded(settings(false), context(Map.of(), List.of())), "None made");

		// Once one is made, none is needed
		String username = "first-" + System.nanoTime();
		this.users.run(mode(CognitoUsersDeployment.MODE_ADMINISTRATOR), context(
				Map.of(CognitoUsersDeployment.USER_USERNAME, username, CognitoUsersDeployment.USER_PASSWORD, PASSWORD),
				new java.util.ArrayList<>()));
		assertFalse(this.users.isAdministratorNeeded(settings(false), context(Map.of(), List.of())));
	}

	@UsesAwsEmulatorTest
	public void onlyCountsAnAdministratorWhoCanStillSignIn() throws Exception {
		noAdministrator();
		CognitoIdentityProviderClient client = cognito.getClient();
		String poolId = cognito.getUserPoolId();
		Map<String, Object> noPassword = settings(false);
		noPassword.put(CognitoUsersDeployment.PASSWORD_ADMINISTRATOR, false);

		// An administrator with only a password, once signing in by password is removed
		String byPassword = "owner-" + System.nanoTime();
		this.users.run(mode(CognitoUsersDeployment.MODE_ADMINISTRATOR), context(
				Map.of(CognitoUsersDeployment.USER_USERNAME, byPassword, CognitoUsersDeployment.USER_PASSWORD, PASSWORD),
				new java.util.ArrayList<>()));
		assertFalse(this.users.isAdministratorNeeded(settings(false), context(Map.of(), List.of())), "By password");
		assertTrue(this.users.isAdministratorNeeded(noPassword, context(Map.of(), List.of())), "Password removed");

		// One signing in with Google, named by Cognito by its provider
		String byGoogle = "Google_" + System.nanoTime();
		client.adminCreateUser((request) -> request.userPoolId(poolId).username(byGoogle)
				.messageAction(software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType.SUPPRESS));
		client.adminAddUserToGroup((request) -> request.userPoolId(poolId).username(byGoogle).groupName("admin"));
		assertTrue(this.users.isAdministratorNeeded(noPassword, context(Map.of(), List.of())), "Google not a provider");
		client.createIdentityProvider((request) -> request.userPoolId(poolId).providerName("Google")
				.providerType(software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderTypeType.GOOGLE)
				.providerDetails(Map.of("client_id", "local-id", "client_secret", "local-secret", "authorize_scopes",
						"openid email profile")));
		try {
			assertFalse(this.users.isAdministratorNeeded(noPassword, context(Map.of(), List.of())), "Google kept");
		} finally {
			client.deleteIdentityProvider((request) -> request.userPoolId(poolId).providerName("Google"));
			client.adminDeleteUser((request) -> request.userPoolId(poolId).username(byGoogle));
		}

		// Google removed, so its administrator can sign in no more
		assertTrue(this.users.isAdministratorNeeded(noPassword, context(Map.of(), List.of())), "Google removed");
	}

	@UsesAwsEmulatorTest
	public void administratorByPassword() throws Exception {
		String username = "keeper-" + System.nanoTime();

		// Asks only the user name and password, whether or not there is one
		List<AfterDeploymentAsk> asks = this.users.getAsks(mode(CognitoUsersDeployment.MODE_ADMINISTRATOR),
				context(Map.of(), List.of()));
		assertEquals(List.of(CognitoUsersDeployment.USER_USERNAME, CognitoUsersDeployment.USER_PASSWORD),
				asks.stream().map(AfterDeploymentAsk::getName).toList());
		assertTrue(asks.get(1).isSecret(), "Never shown");

		// Made, an administrator, signing in with the password given
		List<String> progress = new java.util.ArrayList<>();
		this.users.run(mode(CognitoUsersDeployment.MODE_ADMINISTRATOR), context(
				Map.of(CognitoUsersDeployment.USER_USERNAME, username, CognitoUsersDeployment.USER_PASSWORD, PASSWORD),
				progress));
		signIn(username, PASSWORD);
		assertTrue(isAdministrator(username));
		assertEquals(List.of("Created user " + username + ", an administrator"), progress);
	}

	@UsesAwsEmulatorTest
	public void administratorSignedIn() throws Exception {
		String username = "google_" + System.nanoTime();
		cognito.getClient().adminCreateUser((request) -> request.userPoolId(cognito.getUserPoolId()).username(username)
				.messageAction(software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType.SUPPRESS));
		assertFalse(isAdministrator(username));

		// Asks nothing, as the person signed in
		assertEquals(List.of(), this.users.getAsks(mode(CognitoUsersDeployment.MODE_SIGNED_IN),
				context(Map.of(), List.of())));

		// The user signed in made an administrator
		List<String> progress = new java.util.ArrayList<>();
		this.users.run(mode(CognitoUsersDeployment.MODE_SIGNED_IN),
				context(Map.of(net.officefloor.cloud.cloudformation.AdministratorWay.SIGNED_IN_ANSWER, username), progress));
		assertTrue(isAdministrator(username));
		assertEquals(List.of("Made " + username + " an administrator"), progress);

		// No one signed in, nothing made
		assertThrows(IllegalStateException.class, () -> this.users.run(mode(CognitoUsersDeployment.MODE_SIGNED_IN),
				context(Map.of(), new java.util.ArrayList<>())));
	}

	@UsesAwsEmulatorTest
	public void addUsersAfter() throws Exception {
		String tester = "tester-" + System.nanoTime();

		// Asks for the user, defaulting to not an administrator
		List<AfterDeploymentAsk> asks = this.users.getAsks(settings(true), context(Map.of(), List.of()));
		assertEquals(List.of(CognitoUsersDeployment.USER_USERNAME, CognitoUsersDeployment.USER_PASSWORD,
				CognitoUsersDeployment.USER_ADMINISTRATOR), asks.stream().map(AfterDeploymentAsk::getName).toList());
		assertEquals("no", asks.get(2).getDefaultAnswer());
		assertEquals("Answer yes or no", asks.get(2).check("maybe"));

		// Adds a user who is not an administrator
		List<String> progress = new java.util.ArrayList<>();
		this.users.run(settings(true), context(Map.of(CognitoUsersDeployment.USER_USERNAME, tester,
				CognitoUsersDeployment.USER_PASSWORD, PASSWORD, CognitoUsersDeployment.USER_ADMINISTRATOR, "no"),
				progress));
		signIn(tester, PASSWORD);
		assertFalse(isAdministrator(tester));
		assertEquals(List.of("Created user " + tester), progress);

		// Sets a new password, as for someone locked out, and makes an administrator
		progress.clear();
		this.users.run(settings(true), context(Map.of(CognitoUsersDeployment.USER_USERNAME, tester,
				CognitoUsersDeployment.USER_PASSWORD, OTHER_PASSWORD, CognitoUsersDeployment.USER_ADMINISTRATOR, "YES"),
				progress));
		signIn(tester, OTHER_PASSWORD);
		assertThrows(NotAuthorizedException.class, () -> signIn(tester, PASSWORD));
		assertTrue(isAdministrator(tester));
		assertEquals(List.of("Set a new password for user " + tester + ", an administrator"), progress);
	}

}
