package net.officefloor.cloud.cognito.test;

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
import net.officefloor.cloud.cognito.CognitoConnect;
import net.officefloor.cloud.cognito.CognitoLogin;
import net.officefloor.cloud.cognito.SignInPlugIn;
import net.officefloor.cloud.cognito.SignInPlugIns;
import net.officefloor.cloud.cognito.provider.SignInProvider;
import net.officefloor.cloud.cognito.CognitoLoginManagedObjectSource;
import net.officefloor.cloud.secrets.Secret;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.properties.PropertyConfigurable;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import net.officefloor.cloud.cognito.CognitoUserPoolDeployment;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;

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

	private final String domain = "officecloud-test-" + Long.toHexString(System.nanoTime());

	private volatile LocalHostedLogin hostedLogin;

	private String authorizeEndpoint = LocalHostedLogin.AUTHORIZE_ENDPOINT;

	private final Map<String, String> settings = new HashMap<>();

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
	 * @param providers {@link SignInProvider} instances, used in place of the
	 *                  {@link net.officefloor.cloud.cognito.SignInPlugIn}
	 *                  instances on the class path. Each needs a public
	 *                  constructor taking no arguments, as the deployer makes it
	 *                  again by class name.
	 * @return <code>this</code>.
	 */
	public CognitoExtension signInProvider(SignInProvider... providers) {
		this.providers.addAll(Arrays.asList(providers));
		return this;
	}

	/**
	 * Gives a setting of sign in, to the user pool and the sign in endpoints, as
	 * a property of the {@link CognitoLoginManagedObjectSource}, such as a plug
	 * in's <code>sign.up</code>.
	 *
	 * @param name  Name of the setting.
	 * @param value Value.
	 * @return <code>this</code>.
	 */
	public CognitoExtension setting(String name, String value) {
		this.settings.put(name, value);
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
	 * Obtains the domain of the user pool, for its hosted sign in.
	 *
	 * @return Domain.
	 */
	public String getDomain() {
		return this.domain;
	}

	/**
	 * Sends the browser to a {@link LocalSignInPage} to sign in through a third
	 * party provider, so a person or Playwright can sign in locally in a
	 * browser. Serve {@link #getSignInPage()} at the address.
	 *
	 * @param authorizeEndpoint Address of the page, such as
	 *                          <code>https://localhost:8443/.local/signin/oauth2/authorize</code>.
	 * @return <code>this</code>.
	 */
	public CognitoExtension signInPage(String authorizeEndpoint) {
		this.authorizeEndpoint = authorizeEndpoint;
		return this;
	}

	/**
	 * Obtains the {@link LocalSignInPage}, offering every test user.
	 *
	 * @return {@link LocalSignInPage}.
	 */
	public LocalSignInPage getSignInPage() {
		return new LocalSignInPage(this, this.authorizeEndpoint,
				this.users.stream().map((user) -> user.username).toList(), this.providers);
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
	 * Obtains a {@link CognitoLogin} for the user pool, such as for a plug in's
	 * test to sign in directly.
	 *
	 * @return {@link CognitoLogin}.
	 */
	public CognitoLogin getLogin() {
		Secret clientSecret = new Secret(this.clientSecretName,
				this.client.describeUserPoolClient(
						(request) -> request.userPoolId(this.userPoolId).clientId(this.clientId)).userPoolClient()
						.clientSecret());
		return CognitoLogin.of(this.client, this.userPoolId, this.clientId, this.clientSecretName, this.getIssuer(),
				(name) -> clientSecret);
	}

	/**
	 * Configures {@link CognitoLoginManagedObjectSource} for the emulator.
	 *
	 * @param managedObjectSource Configuration of the
	 *                            {@link CognitoLoginManagedObjectSource}.
	 */
	public void configure(PropertyConfigurable managedObjectSource) {
		// The user pool is the application's own, described while compiling
		managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_CLIENT_SECRET,
				this.clientSecretName);
		for (Map.Entry<String, String> setting : this.settings.entrySet()) {
			managedObjectSource.addProperty(setting.getKey(), setting.getValue());
		}
		if (this.providers.size() > 0) {
			managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_DOMAIN, this.domain);
			managedObjectSource.addProperty(CognitoLoginManagedObjectSource.PROPERTY_CALLBACK_URL, this.callbackUrl);
		}
	}


	/**
	 * Obtains the plug ins of the test: those on the class path that are not a
	 * third party, such as the user name and password, and the third parties the
	 * test chose.
	 *
	 * @return {@link SignInPlugIn} instances.
	 */
	private List<SignInPlugIn> plugIns() {
		List<SignInPlugIn> plugIns = new ArrayList<>();
		SignInPlugIns.setOverride(null);
		for (SignInPlugIn plugIn : SignInPlugIns.load(CognitoExtension.class.getClassLoader())) {
			if (plugIn.getSignInProvider().isEmpty()) {
				plugIns.add(plugIn);
			}
		}
		plugIns.addAll(this.providers);
		plugIns.add(new StandInSignIn());
		return plugIns;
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
		this.client = this.emulator.client(CognitoIdentityProviderClient.builder());
		AwsDeployment deployment = this.emulator.getDeployment();
		CloudFormationTemplate template = deployment.getTemplate();
		template.secretsPath(this.secrets.getPath());

		// Emailed codes are read through a function, for tests only
		if (this.isEmailCodes) {
			this.mailbox = new CognitoMailbox(this.emulator);
			CognitoMailbox emails = this.mailbox;
			this.emulator.adjust("AWS::Cognito::UserPool", (properties) -> properties.put("LambdaConfig",
					Map.of("KMSKeyID", emails.getKeyArn(), "CustomEmailSender",
							Map.of("LambdaArn", emails.getFunctionArn(), "LambdaVersion", "V1_0"))));
		}

		// Made up details for the third party providers, as a developer provides
		for (SignInProvider provider : this.providers) {
			for (String detail : provider.getSecretDetails()) {
				String value = SignInProvider.PRIVATE_KEY.equals(detail) ? privateKeyPem()
						: "test-" + provider.getId() + "-" + detail;
				this.emulator.provideSecret(provider.getSecretName(detail), value);
				template.requireSecret(provider.getSecretName(detail), CloudFormationTemplate.SecretSource.PROVIDED,
						provider.getName() + " " + detail);
			}
		}

		// The same user pool the application describes, deployed now so tests can
		// use it from the start
		CognitoUserPoolDeployment.describe(template,
				new CognitoUserPoolDeployment.Options(CognitoUserPoolDeployment.DEFAULT_USER_POOL)
						.settings(this.settings).plugIns(this.plugIns(), this.callbackUrl, this.domain)
						.clientSecretName(this.clientSecretName));
		deployment.ensureDeployed();
		this.userPoolId = deployment
				.getSetting(CognitoUserPoolDeployment.userPoolIdSetting(CognitoUserPoolDeployment.DEFAULT_USER_POOL));
		this.clientId = deployment
				.getSetting(CognitoUserPoolDeployment.clientIdSetting(CognitoUserPoolDeployment.DEFAULT_USER_POOL));
		if (this.mailbox != null) {
			this.mailbox.allow(
					this.client.describeUserPool((request) -> request.userPoolId(this.userPoolId)).userPool().arn());
		}

		// Test data: the users
		for (User user : this.users) {
			this.client.adminCreateUser((request) -> request.userPoolId(this.userPoolId).username(user.username)
					.messageAction("SUPPRESS"));
			this.client.adminSetUserPassword((request) -> request.userPoolId(this.userPoolId)
					.username(user.username).password(user.password).permanent(true));
			for (String group : user.groups) {
				try {
					this.client.createGroup((request) -> request.userPoolId(this.userPoolId).groupName(group));
				} catch (software.amazon.awssdk.services.cognitoidentityprovider.model.GroupExistsException ex) {
					// Group already exists, such as the administrator role
				}
				this.client.adminAddUserToGroup(
						(request) -> request.userPoolId(this.userPoolId).username(user.username).groupName(group));
			}
		}

		// Stand in for Cognito's hosted sign in, which the emulator does not serve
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
		SignInPlugIns.setOverride(this.plugIns());
		CognitoConnect.setConnection(new CognitoConnect.Connection(
				() -> this.emulator.client(CognitoIdentityProviderClient.builder()), ssl,
				(details) -> this.hostedLogin = new LocalHostedLogin(this.authorizeEndpoint, details, providerNames,
						standInClient, passwords::get)));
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
				// The user pool is removed with the stack
				this.client.close();
			}
		} finally {
			this.client = null;
			this.userPoolId = null;
			this.hostedLogin = null;
			this.mailbox = null;
			this.clientId = null;
			CognitoConnect.setConnection(null);
			SignInPlugIns.setOverride(null);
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
