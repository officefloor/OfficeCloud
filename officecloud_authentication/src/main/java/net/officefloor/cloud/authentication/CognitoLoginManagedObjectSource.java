package net.officefloor.cloud.authentication;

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
	 * Required with providers.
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

	private List<SignInProvider> providers;

	private CognitoHostedLogin hostedLogin;

	private String clientId;

	private String clientSecretName;

	private String issuer;

	private CognitoConnect.Connection connection;

	private CognitoLogin.Service service;

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		context.addProperty(PROPERTY_USER_POOL_ID, "User pool");
		context.addProperty(PROPERTY_CLIENT_ID, "App client");
	}

	@Override
	protected void loadMetaData(MetaDataContext<Dependencies, None> context) throws Exception {
		ManagedObjectSourceContext<None> mosContext = context.getManagedObjectSourceContext();

		// Obtain the configuration
		this.userPoolId = mosContext.getProperty(PROPERTY_USER_POOL_ID);
		this.clientId = mosContext.getProperty(PROPERTY_CLIENT_ID);
		this.clientSecretName = mosContext.getProperty(PROPERTY_CLIENT_SECRET, DEFAULT_CLIENT_SECRET);
		this.issuer = mosContext.getProperty(PROPERTY_ISSUER, null);
		this.mfaIssuer = mosContext.getProperty(PROPERTY_MFA_ISSUER, DEFAULT_MFA_ISSUER);
		this.isSignUpEnabled = Boolean.parseBoolean(mosContext.getProperty(PROPERTY_SIGN_UP, "false"));
		this.adminRole = mosContext.getProperty(PROPERTY_ADMIN_ROLE, DEFAULT_ADMIN_ROLE);
		if (this.adminRole.isBlank()) {
			throw new IllegalArgumentException(PROPERTY_ADMIN_ROLE + " must name a role");
		}
		if (this.issuer == null) {
			this.issuer = CognitoLogin.getAwsIssuer(this.userPoolId);
		}

		// Capture the connection (start may be on another thread)
		this.connection = CognitoConnect.getConnection(CognitoLogin.getRegion(this.userPoolId));

		// Third party providers, through Cognito's hosted sign in
		this.providers = SignInProvider.parse(mosContext.getProperty(PROPERTY_PROVIDERS, null));

		// Declare each provider's details as provided secrets, from the
		// developer's local secrets file (no side effects)
		AwsDeployment.getCurrent().ifPresent((deployment) -> {
			for (SignInProvider provider : this.providers) {
				for (String detail : provider.getSecretDetails()) {
					deployment.getTemplate().requireSecret(provider.getSecretName(detail),
							CloudFormationTemplate.SecretSource.PROVIDED,
							provider.getName() + " " + detail + ", issued by " + provider.getName());
				}
			}
		});
		this.hostedLogin = null;
		if (this.providers.size() > 0) {
			String domainUrl = mosContext.getProperty(PROPERTY_DOMAIN_URL);
			String callbackUrl = mosContext.getProperty(PROPERTY_CALLBACK_URL);
			this.hostedLogin = this.connection.getHostedLoginFactory().create(new CognitoHostedLogin.Details(
					domainUrl, this.clientId, callbackUrl, this.connection.getSslContext()));
		}

		// Load the meta-data
		context.setObjectClass(CognitoLogin.class);
		context.setManagedObjectClass(CognitoLoginManagedObject.class);
		context.addDependency(Dependencies.SECRETS, Secrets.class);
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Create the shared Cognito details
		CognitoIdentityProviderClient client = this.connection.getClientFactory().get();
		this.service = new CognitoLogin.Service(client, this.userPoolId, this.clientId, this.clientSecretName,
				this.issuer, this.providers, this.hostedLogin);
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
