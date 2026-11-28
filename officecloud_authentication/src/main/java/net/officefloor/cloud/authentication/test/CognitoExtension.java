package net.officefloor.cloud.authentication.test;

import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.authentication.CognitoConnect;
import net.officefloor.cloud.authentication.SessionCipher;
import net.officefloor.cloud.authentication.CognitoLoginManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.properties.PropertyConfigurable;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExplicitAuthFlowsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolClientType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolTierType;

/**
 * <p>
 * {@link Extension} that sets up Cognito in AWS Emulator: an Essentials tier
 * user pool, an app client with a secret, and users. The client secret is put
 * into {@link SecretsExtension}.
 *
 * <pre>
 * &#64;RegisterExtension
 * &#64;Order(1)
 * static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();
 *
 * &#64;RegisterExtension
 * &#64;Order(2)
 * static final SecretsExtension secrets = new SecretsExtension(emulator);
 *
 * &#64;RegisterExtension
 * &#64;Order(3)
 * static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).user("daniel", "Passw0rd!", "admin");
 * </pre>
 *
 * Requires <code>officecloud_awsemulator</code> as a test dependency.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

	/**
	 * User to create.
	 */
	private static class User {

		private final String username;

		private final String password;

		private final String[] groups;

		private User(String username, String password, String[] groups) {
			this.username = username;
			this.password = password;
			this.groups = groups;
		}
	}

	private final AbstractAwsEmulatorConnectJunit emulator;

	private final SecretsExtension secrets;

	private final List<User> users = new ArrayList<>();

	private String clientSecretName = CognitoLoginManagedObjectSource.DEFAULT_CLIENT_SECRET;

	private CognitoIdentityProviderClient client;

	private String userPoolId;

	private String clientId;

	private boolean isEach = true;

	/**
	 * Instantiate.
	 *
	 * @param emulator AWS Emulator.
	 * @param secrets  {@link SecretsExtension} to hold the client secret.
	 */
	public CognitoExtension(AbstractAwsEmulatorConnectJunit emulator, SecretsExtension secrets) {
		this.emulator = emulator;
		this.secrets = secrets;
	}

	/**
	 * Adds a user, with a permanent password.
	 *
	 * @param username User name.
	 * @param password Password. Must meet the default Cognito password policy.
	 * @param groups   Groups, which are the user's roles.
	 * @return <code>this</code>.
	 */
	public CognitoExtension user(String username, String password, String... groups) {
		this.users.add(new User(username, password, groups));
		return this;
	}

	/**
	 * Specifies the name of the secret holding the client secret.
	 *
	 * @param clientSecretName Name of the secret.
	 * @return <code>this</code>.
	 */
	public CognitoExtension clientSecretName(String clientSecretName) {
		this.clientSecretName = clientSecretName;
		return this;
	}

	/**
	 * Obtains the user pool identifier.
	 *
	 * @return User pool identifier.
	 */
	public String getUserPoolId() {
		return this.userPoolId;
	}

	/**
	 * Obtains the app client identifier.
	 *
	 * @return App client identifier.
	 */
	public String getClientId() {
		return this.clientId;
	}

	/**
	 * Obtains the issuer of the emulator's tokens.
	 *
	 * @return Issuer.
	 */
	public String getIssuer() {
		return this.emulator.getEndpoint().toString() + "/" + this.userPoolId;
	}

	/**
	 * Obtains the {@link CognitoIdentityProviderClient} connected to the
	 * emulator, such as to add more users in a test.
	 *
	 * @return {@link CognitoIdentityProviderClient}.
	 */
	public CognitoIdentityProviderClient getClient() {
		return this.client;
	}

	/**
	 * Configures {@link CognitoLoginManagedObjectSource} for the emulator.
	 *
	 * @param managedObjectSource Configuration of the
	 *                            {@link CognitoLoginManagedObjectSource}.
	 */
	public void configure(PropertyConfigurable managedObjectSource) {
		managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_USER_POOL_ID, this.userPoolId);
		managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_CLIENT_ID, this.clientId);
		managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_CLIENT_SECRET,
				this.clientSecretName);
		managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_ISSUER, this.getIssuer());
	}

	/**
	 * Sets up Cognito.
	 *
	 * @throws Exception If fails to set up.
	 */
	protected void setUp() throws Exception {

		// Avoid setting up if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		// Create the user pool, always on the Essentials tier
		this.client = this.emulator.client(CognitoIdentityProviderClient.builder());
		this.userPoolId = this.client
				.createUserPool((request) -> request.poolName("officecloud").userPoolTier(UserPoolTierType.ESSENTIALS))
				.userPool().id();

		// Create the app client with a secret
		UserPoolClientType appClient = this.client.createUserPoolClient((request) -> request
				.userPoolId(this.userPoolId).clientName("officecloud").generateSecret(true)
				.explicitAuthFlows(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH,
						ExplicitAuthFlowsType.ALLOW_REFRESH_TOKEN_AUTH))
				.userPoolClient();
		this.clientId = appClient.clientId();
		this.secrets.putSecret(this.clientSecretName, appClient.clientSecret());

		// Key to encrypt the session tokens
		this.secrets.putSecret(SessionCipher.DEFAULT_KEY_SECRET, SessionCipher.generateKey());

		// Create the users
		for (User user : this.users) {
			this.client.adminCreateUser((request) -> request.userPoolId(this.userPoolId).username(user.username)
					.messageAction("SUPPRESS"));
			this.client.adminSetUserPassword((request) -> request.userPoolId(this.userPoolId)
					.username(user.username).password(user.password).permanent(true));
			for (String group : user.groups) {
				try {
					this.client.createGroup((request) -> request.userPoolId(this.userPoolId).groupName(group));
				} catch (software.amazon.awssdk.services.cognitoidentityprovider.model.GroupExistsException ex) {
					// Group already created for another user
				}
				this.client.adminAddUserToGroup(
						(request) -> request.userPoolId(this.userPoolId).username(user.username).groupName(group));
			}
		}

		// Connect sign in to the emulator
		SSLContext ssl = SSLContext.getInstance("TLS");
		ssl.init(null, this.emulator.getTrustManagers(), null);
		CognitoConnect.setConnection(new CognitoConnect.Connection(
				() -> this.emulator.client(CognitoIdentityProviderClient.builder()), ssl));
	}

	/**
	 * Removes Cognito.
	 */
	protected void tearDown() {

		// Avoid if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		try {
			if (this.client != null) {
				if (this.userPoolId != null) {
					this.client.deleteUserPool((request) -> request.userPoolId(this.userPoolId));
				}
				this.client.close();
			}
		} finally {
			this.client = null;
			this.userPoolId = null;
			this.clientId = null;
			CognitoConnect.setConnection(null);
		}
	}

	/*
	 * ================== Extension ===================
	 */

	@Override
	public void beforeAll(ExtensionContext context) throws Exception {
		this.setUp();
		this.isEach = false;
	}

	@Override
	public void beforeEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.setUp();
		}
	}

	@Override
	public void afterEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.tearDown();
		}
	}

	@Override
	public void afterAll(ExtensionContext context) throws Exception {
		if (!this.isEach) {
			this.tearDown();
		}
	}

}
