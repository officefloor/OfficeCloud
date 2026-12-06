package net.officefloor.cloud.authentication;

import java.net.URI;
import java.util.List;

import net.officefloor.cloud.authentication.provider.SignInProvider;
import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.CoordinatingManagedObject;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.ObjectRegistry;
import net.officefloor.frame.api.managedobject.source.ManagedObjectExecuteContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectService;
import net.officefloor.frame.api.managedobject.source.ManagedObjectServiceContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSourceContext;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;

/**
 * <p>
 * {@link ManagedObjectSource} providing {@link CognitoLogin}.
 * <p>
 * Depends on {@link Secrets} for the app client secret.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLoginManagedObjectSource
		extends AbstractManagedObjectSource<CognitoLoginManagedObjectSource.Dependencies, None> {

	/**
	 * Dependencies.
	 */
	public static enum Dependencies {
		SECRETS
	}

	/**
	 * Property for the user pool identifier, such as
	 * <code>us-east-1_abc123</code>.
	 */
	public static final String PROPERTY_USER_POOL_ID = "user.pool.id";

	/**
	 * Property for the app client identifier.
	 */
	public static final String PROPERTY_CLIENT_ID = "client.id";

	/**
	 * Property for the name of the secret holding the app client secret.
	 */
	public static final String PROPERTY_CLIENT_SECRET = "client.secret";

	/**
	 * Default name of the secret holding the app client secret.
	 */
	public static final String DEFAULT_CLIENT_SECRET = "cognito.client.secret";

	/**
	 * Property for the token issuer. Defaults to the AWS issuer for the user pool.
	 * Set only to use a different Cognito endpoint, such as AWS Emulator.
	 */
	public static final String PROPERTY_ISSUER = "issuer";

	/**
	 * Property for the name of the user pool this application manages, when no
	 * {@link #PROPERTY_USER_POOL_ID} is given. Applications naming the same user
	 * pool share it.
	 */
	public static final String PROPERTY_USER_POOL = "user.pool";

	/**
	 * Property for the user pool's domain prefix, for sign in through third party
	 * providers, such as <code>example-app</code>.
	 */
	public static final String PROPERTY_DOMAIN = "domain";

	/**
	 * Property for the third party providers users may sign in through,
	 * separated by commas. Each is a ready made provider, such as
	 * <code>google</code>, or the class name of a
	 * {@link net.officefloor.cloud.authentication.provider.SignInProvider}.
	 */
	public static final String PROPERTY_PROVIDERS = "providers";

	/**
	 * Property for the address of the user pool domain, such as
	 * <code>https://example.auth.us-east-1.amazoncognito.com</code>. Required with
	 * providers.
	 */
	public static final String PROPERTY_DOMAIN_URL = "domain.url";

	/**
	 * Property for the address Cognito returns the browser to after signing in
	 * through a provider, such as <code>https://app.example.com/auth/callback</code>.
	 * Required with providers. A path, such as <code>/auth/callback</code>, is on
	 * the application's address the deployer gives behind CloudFront.
	 */
	public static final String PROPERTY_CALLBACK_URL = "callback.url";

	/**
	 * Property for the name shown for this application in authenticator apps.
	 */
	public static final String PROPERTY_MFA_ISSUER = "mfa.issuer";

	/**
	 * Default name shown in authenticator apps.
	 */
	public static final String DEFAULT_MFA_ISSUER = "OfficeCloud";

	/**
	 * Property to let users sign themselves up. <code>false</code> by default.
	 * Must match the user pool, which only allows it when set up to.
	 */
	public static final String PROPERTY_SIGN_UP = "sign.up";

	/**
	 * Property for the role, a Cognito group, needed to invite users.
	 */
	public static final String PROPERTY_ADMIN_ROLE = "admin.role";

	/**
	 * Default role needed to invite users.
	 */
	public static final String DEFAULT_ADMIN_ROLE = "admin";

	private String adminRole;

	private String mfaIssuer;

	private boolean isSignUpEnabled;

	private String userPoolId;

	private String userPool;

	private String domainUrl;

	private String callbackUrl;

	private AwsDeployment deployment;

	private CognitoConnect.Connection connectionOverride;

	private List<SignInProvider> providers;

	private CognitoHostedLogin hostedLogin;

	private String clientId;

	private String clientSecretName;

	private String issuer;

	private CognitoConnect.Connection connection;

	private CognitoLogin.Service service;

	/**
	 * Obtains the endpoint given to the AWS SDK by environment variable, as for a
	 * Lambda function run locally against AWS Emulator, whose tokens name it as
	 * their issuer.
	 *
	 * @param environment Reads an environment variable.
	 * @return Endpoint, or <code>null</code> for AWS as normal.
	 */
	static URI environmentEndpoint(java.util.function.Function<String, String> environment) {
		for (String name : new String[] { "AWS_ENDPOINT_URL_COGNITO_IDENTITY_PROVIDER", "AWS_ENDPOINT_URL" }) {
			String value = environment.apply(name);
			if ((value != null) && !value.isBlank()) {
				return URI.create(value.trim());
			}
		}
		return null;
	}

	/**
	 * Obtains the issuer of AWS Emulator's tokens. It names its own address,
	 * <code>127.0.0.1</code>, even when reached as <code>localhost</code>, as a
	 * function run locally reaches it.
	 *
	 * @param endpoint Endpoint of the emulator.
	 * @param poolId   Id of the user pool.
	 * @return Issuer.
	 */
	static String emulatorIssuer(URI endpoint, String poolId) {
		String host = "localhost".equalsIgnoreCase(endpoint.getHost()) ? "127.0.0.1" : endpoint.getHost();
		return endpoint.getScheme() + "://" + host + ((endpoint.getPort() >= 0) ? ":" + endpoint.getPort() : "") + "/"
				+ poolId;
	}

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties: the user pool is managed unless one is named
	}

	@Override
	protected void loadMetaData(MetaDataContext<Dependencies, None> context) throws Exception {
		ManagedObjectSourceContext<None> mosContext = context.getManagedObjectSourceContext();

		// Obtain the configuration
		this.userPoolId = mosContext.getProperty(PROPERTY_USER_POOL_ID, null);
		this.clientSecretName = mosContext.getProperty(PROPERTY_CLIENT_SECRET, DEFAULT_CLIENT_SECRET);
		this.issuer = mosContext.getProperty(PROPERTY_ISSUER, null);
		this.mfaIssuer = mosContext.getProperty(PROPERTY_MFA_ISSUER, DEFAULT_MFA_ISSUER);
		this.isSignUpEnabled = Boolean.parseBoolean(mosContext.getProperty(PROPERTY_SIGN_UP, "false"));
		this.adminRole = mosContext.getProperty(PROPERTY_ADMIN_ROLE, DEFAULT_ADMIN_ROLE);
		if (this.adminRole.isBlank()) {
			throw new IllegalArgumentException(PROPERTY_ADMIN_ROLE + " must name a role");
		}
		this.providers = SignInProvider.parse(mosContext.getProperty(PROPERTY_PROVIDERS, null));
		this.domainUrl = mosContext.getProperty(PROPERTY_DOMAIN_URL, null);
		this.callbackUrl = mosContext.getProperty(PROPERTY_CALLBACK_URL, null);
		if ((this.providers.size() > 0) && (this.callbackUrl == null)) {
			throw new IllegalArgumentException(PROPERTY_CALLBACK_URL + " is needed for sign in providers");
		}

		// Capture the connection (start may be on another thread)
		this.deployment = AwsDeployment.getCurrent().orElse(null);
		this.connectionOverride = CognitoConnect.getOverride();

		// Describe the infrastructure for the deployment (no side effects)
		if (this.deployment != null) {
			for (SignInProvider provider : this.providers) {
				for (String detail : provider.getSecretDetails()) {
					this.deployment.getTemplate().requireSecret(provider.getSecretName(detail),
							CloudFormationTemplate.SecretSource.PROVIDED,
							provider.getName() + " " + detail + ", issued by " + provider.getName());
				}
			}
		}
		if (this.userPoolId == null) {

			// Managed user pool, described from the same settings as the SDK uses
			this.userPool = mosContext.getProperty(PROPERTY_USER_POOL, CognitoUserPoolDeployment.DEFAULT_USER_POOL);
			String domain = mosContext.getProperty(PROPERTY_DOMAIN, null);
			if ((this.providers.size() > 0) && (domain == null) && (this.domainUrl == null)) {
				throw new IllegalArgumentException(PROPERTY_DOMAIN + " is needed for sign in providers");
			}
			if (this.deployment != null) {
				CognitoUserPoolDeployment.describe(this.deployment.getTemplate(),
						new CognitoUserPoolDeployment.Options(this.userPool).signUp(this.isSignUpEnabled)
								.providers(this.providers, this.callbackUrl, domain).adminRole(this.adminRole)
								.clientSecretName(this.clientSecretName));
			}
			if ((this.domainUrl == null) && (domain != null)) {
				this.domainUrl = "https://" + domain + ".auth.${region}.amazoncognito.com";
			}
		} else {

			// Existing user pool
			this.clientId = mosContext.getProperty(PROPERTY_CLIENT_ID);
		}
		if ((this.providers.size() > 0) && (this.domainUrl == null)) {
			throw new IllegalArgumentException(PROPERTY_DOMAIN_URL + " is needed for sign in providers");
		}

		// Load the meta-data
		context.setObjectClass(CognitoLogin.class);
		context.setManagedObjectClass(CognitoLoginManagedObject.class);
		context.addDependency(Dependencies.SECRETS, Secrets.class);
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Managed user pool: ensure it exists, then read its ids
		String poolId = this.userPoolId;
		String appClientId = this.clientId;
		if (poolId == null) {
			if (this.deployment != null) {
				this.deployment.ensureDeployed();
				poolId = this.deployment.getSetting(CognitoUserPoolDeployment.userPoolIdSetting(this.userPool));
				appClientId = this.deployment.getSetting(CognitoUserPoolDeployment.clientIdSetting(this.userPool));
			} else {
				poolId = AwsDeployment.environmentSetting(CognitoUserPoolDeployment.userPoolIdSetting(this.userPool));
				appClientId = AwsDeployment.environmentSetting(CognitoUserPoolDeployment.clientIdSetting(this.userPool));
			}
		}

		// Issuer of the tokens
		String tokenIssuer = this.issuer;
		if (tokenIssuer == null) {
			URI endpoint = (this.deployment == null) ? environmentEndpoint(System::getenv)
					: this.deployment.getEndpoint().orElse(null);
			tokenIssuer = (endpoint != null) ? emulatorIssuer(endpoint, poolId) : CognitoLogin.getAwsIssuer(poolId);
		}

		// Connection to Cognito
		this.connection = (this.connectionOverride != null) ? this.connectionOverride
				: (this.deployment != null) ? CognitoConnect.getConnection(this.deployment)
						: CognitoConnect.getConnection(CognitoLogin.getRegion(poolId));

		// Hosted sign in, for third party providers
		this.hostedLogin = null;
		if (this.providers.size() > 0) {
			String domain = this.domainUrl.replace("${region}", CognitoLogin.getRegion(poolId));
			String callback = this.callbackUrl.startsWith("/")
					? FrontDoor.runningOrigin().orElse(FrontDoor.UNKNOWN_ORIGIN) + this.callbackUrl
					: this.callbackUrl;
			this.hostedLogin = this.connection.getHostedLoginFactory().create(
					new CognitoHostedLogin.Details(domain, appClientId, callback, this.connection.getSslContext()));
		}

		// Create the shared Cognito details
		CognitoIdentityProviderClient client = this.connection.getClientFactory().get();
		this.service = new CognitoLogin.Service(client, poolId, appClientId, this.clientSecretName, tokenIssuer,
				this.providers, this.hostedLogin);
		this.service.mfaIssuer = this.mfaIssuer;
		this.service.isSignUpEnabled = this.isSignUpEnabled;
		this.service.adminRole = this.adminRole;

		// Close the client on stop
		context.addService(new ManagedObjectService<None>() {

			@Override
			public void startServicing(ManagedObjectServiceContext<None> serviceContext) throws Exception {
				// Already started
			}

			@Override
			public void stopServicing() {
				client.close();
			}
		});
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return new CognitoLoginManagedObject();
	}

	/**
	 * {@link ManagedObject} for {@link CognitoLogin}.
	 */
	private class CognitoLoginManagedObject implements CoordinatingManagedObject<Dependencies> {

		private CognitoLogin login;

		@Override
		public void loadObjects(ObjectRegistry<Dependencies> registry) throws Throwable {
			Secrets secrets = (Secrets) registry.getObject(Dependencies.SECRETS);
			this.login = new CognitoLogin(CognitoLoginManagedObjectSource.this.service, secrets);
		}

		@Override
		public Object getObject() throws Throwable {
			return this.login;
		}
	}

}
