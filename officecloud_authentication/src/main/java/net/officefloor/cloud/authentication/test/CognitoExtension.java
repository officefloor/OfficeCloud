package net.officefloor.cloud.authentication.test;

import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.authentication.CognitoConnect;
import net.officefloor.cloud.authentication.CognitoUserPoolSettings;
import net.officefloor.cloud.authentication.SessionCipher;
import net.officefloor.cloud.authentication.captcha.AltchaCaptcha;
import net.officefloor.cloud.authentication.provider.AppleSignIn;
import net.officefloor.cloud.authentication.provider.SignInProvider;
import net.officefloor.cloud.secrets.Secret;
import net.officefloor.cloud.secrets.SecretNotFoundException;
import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.authentication.CognitoLoginManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.properties.PropertyConfigurable;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolClientType;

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
 * static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).user("daniel", "Local-Passw0rd!", "admin");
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

	private final List<SignInProvider> providers = new ArrayList<>();

	private String callbackUrl = "https://localhost/auth/callback";

	private String domain;

	private volatile LocalHostedLogin hostedLogin;

	private boolean isSignUp = false;

	private boolean isEmailCodes = false;

	private CognitoMailbox mailbox;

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
	 * Adds third party providers users may sign in through. Each is set up in the
	 * user pool, with made up details put into the secrets. Signing in through
	 * them is stood in for by {@link LocalHostedLogin}.
	 *
	 * @param providers {@link SignInProvider} instances. Each needs a public
	 *                  constructor with no arguments, as it is configured by
	 *                  class name.
	 * @return <code>this</code>.
	 */
	public CognitoExtension signInProvider(SignInProvider... providers) {
		this.providers.addAll(Arrays.asList(providers));
		return this;
	}

	/**
	 * Lets users sign themselves up, in the user pool and the sign in endpoints.
	 *
	 * @return <code>this</code>.
	 */
	public CognitoExtension selfSignUp() {
		this.isSignUp = true;
		return this;
	}

	/**
	 * Reads the codes Cognito emails, for {@link #emailedCode(String)}. Needs the
	 * <code>kms</code>, <code>lambda</code> and <code>cloudwatchlogs</code>
	 * modules of the AWS SDK as test dependencies.
	 *
	 * @return <code>this</code>.
	 */
	public CognitoExtension emailCodes() {
		this.isEmailCodes = true;
		return this;
	}

	/**
	 * Obtains the next code, or temporary password, Cognito emailed to a user.
	 *
	 * @param username User name, as Cognito knows the user.
	 * @return Code, or temporary password.
	 */
	public String emailedCode(String username) {
		if (this.mailbox == null) {
			throw new IllegalStateException("Turn on emailCodes() to read emailed codes");
		}
		return this.mailbox.code(username);
	}

	/**
	 * Specifies the address Cognito returns the browser to after a third party
	 * sign in.
	 *
	 * @param callbackUrl Callback address.
	 * @return <code>this</code>.
	 */
	public CognitoExtension callbackUrl(String callbackUrl) {
		this.callbackUrl = callbackUrl;
		return this;
	}

	/**
	 * Obtains the address Cognito returns the browser to.
	 *
	 * @return Callback address.
	 */
	public String getCallbackUrl() {
		return this.callbackUrl;
	}

	/**
	 * Signs in at the third party provider as a test user, standing in for
	 * Cognito and the provider.
	 *
	 * @param authorizeUrl Address the browser was sent to.
	 * @param username     Test user, added with {@link #user}.
	 * @return Address the browser returns to, with the code and state.
	 */
	public String signInAt(String authorizeUrl, String username) {
		LocalHostedLogin login = this.hostedLogin;
		if (login == null) {
			throw new IllegalStateException("No third party sign in configured");
		}
		return login.signInAt(authorizeUrl, username);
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
		if (this.isSignUp) {
			managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_SIGN_UP, "true");
		}
		if (this.providers.size() > 0) {
			managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_PROVIDERS, String.join(",",
					this.providers.stream().map((provider) -> provider.getClass().getName()).toList()));
			managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_DOMAIN_URL,
					this.emulator.getEndpoint().toString() + "/" + this.domain);
			managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_CALLBACK_URL, this.callbackUrl);
		}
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
		if (this.isEmailCodes) {
			this.mailbox = new CognitoMailbox(this.emulator);
		}
		CognitoMailbox emails = this.mailbox;
		this.userPoolId = this.client.createUserPool((request) -> {
			CognitoUserPoolSettings.userPool(request.poolName("officecloud"), this.isSignUp);
			if (emails != null) {
				request.lambdaConfig((lambda) -> lambda.kmsKeyID(emails.getKeyArn()).customEmailSender(
						(sender) -> sender.lambdaArn(emails.getFunctionArn()).lambdaVersion("V1_0")));
			}
		}).userPool().id();
		if (emails != null) {
			emails.allow(this.client.describeUserPool((request) -> request.userPoolId(this.userPoolId)).userPool()
					.arn());
		}
		this.client.setUserPoolMfaConfig((request) -> CognitoUserPoolSettings.mfa(request, this.userPoolId));

		// Third party providers, with made up details
		if (this.providers.size() > 0) {
			this.domain = "officecloud-" + Long.toHexString(System.nanoTime());
			this.client.createUserPoolDomain((request) -> request.userPoolId(this.userPoolId).domain(this.domain));
			Map<String, String> details = new HashMap<>();
			for (SignInProvider provider : this.providers) {
				for (String detail : provider.getSecretDetails()) {
					String value = AppleSignIn.PRIVATE_KEY.equals(detail) ? privateKeyPem()
							: "test-" + provider.getId() + "-" + detail;
					details.put(provider.getSecretName(detail), value);
					this.secrets.putSecret(provider.getSecretName(detail), value);
				}
			}
			Secrets providerSecrets = (name) -> {
				String value = details.get(name);
				if (value == null) {
					throw new SecretNotFoundException(name);
				}
				return new Secret(name, value);
			};
			for (SignInProvider provider : this.providers) {
				this.client.createIdentityProvider((request) -> CognitoUserPoolSettings.identityProvider(request,
						this.userPoolId, provider, providerSecrets));
			}
		}

		// Create the app client with a secret
		UserPoolClientType appClient = this.client.createUserPoolClient((request) -> CognitoUserPoolSettings
				.appClient(request.userPoolId(this.userPoolId).clientName("officecloud"), this.callbackUrl,
						this.providers))
				.userPoolClient();
		this.clientId = appClient.clientId();
		this.secrets.putSecret(this.clientSecretName, appClient.clientSecret());

		// Key to encrypt the session tokens
		this.secrets.putSecret(SessionCipher.DEFAULT_KEY_SECRET, SessionCipher.generateKey());

		// Key for the CAPTCHA on self sign up
		this.secrets.putSecret(AltchaCaptcha.DEFAULT_KEY_SECRET, AltchaCaptcha.generateKey());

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
		Map<String, String> providerNames = new HashMap<>();
		for (SignInProvider provider : this.providers) {
			providerNames.put(provider.getName(), provider.getId());
		}
		Map<String, String> passwords = new HashMap<>();
		for (User user : this.users) {
			passwords.put(user.username, user.password);
		}
		CognitoIdentityProviderClient standInClient = this.client;
		CognitoConnect.setConnection(new CognitoConnect.Connection(
				() -> this.emulator.client(CognitoIdentityProviderClient.builder()), ssl,
				(details) -> this.hostedLogin = new LocalHostedLogin(details, providerNames, standInClient,
						passwords::get)));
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
				if (this.mailbox != null) {
					this.mailbox.close();
				}
				if ((this.userPoolId != null) && (this.domain != null)) {
					this.client.deleteUserPoolDomain(
							(request) -> request.userPoolId(this.userPoolId).domain(this.domain));
				}
				if (this.userPoolId != null) {
					this.client.deleteUserPool((request) -> request.userPoolId(this.userPoolId));
				}
				this.client.close();
			}
		} finally {
			this.client = null;
			this.userPoolId = null;
			this.domain = null;
			this.hostedLogin = null;
			this.mailbox = null;
			this.clientId = null;
			CognitoConnect.setConnection(null);
		}
	}

	/**
	 * Creates a made up Apple private key, in PEM form.
	 *
	 * @return Private key in PEM form.
	 */
	private static String privateKeyPem() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
			generator.initialize(new ECGenParameterSpec("secp256r1"));
			byte[] encoded = generator.generateKeyPair().getPrivate().getEncoded();
			return "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(encoded)
					+ "\n-----END PRIVATE KEY-----";
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to create test private key", ex);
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
