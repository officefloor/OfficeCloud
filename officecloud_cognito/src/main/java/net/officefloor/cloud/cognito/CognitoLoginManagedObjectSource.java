package net.officefloor.cloud.cognito;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.officefloor.cloud.cognito.provider.SignInProvider;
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
import net.officefloor.cloud.cloudformation.ComponentSettings;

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
	 * Name of the component, as in the catalogue.
	 */
	public static final String COMPONENT = "cognito";

	/**
	 * File of the settings an installer keeps, such as a provider's
	 * <code>domain</code>, as {@link ComponentSettings} says. What Java gives
	 * wins.
	 */
	public static final String SETTINGS_FILE = ComponentSettings.file("officecloud", COMPONENT);

	/**
	 * Property for the address of the user pool domain, such as
	 * <code>https://example.auth.us-east-1.amazoncognito.com</code>. Required with
	 * providers.
	 */
	public static final String PROPERTY_DOMAIN_URL = "domain.url";

	/**
	 * Environment variable giving the address standing in for the user pool's
	 * domain, set only when the application runs locally, so signing in through
	 * a provider shows a page of this computer's listing the seed users, never
	 * the provider itself. See
	 * {@link net.officefloor.cloud.cognito.test.CognitoLocalSignIn}.
	 */
	public static final String LOCAL_SIGN_IN_VARIABLE = "OFFICECLOUD_COGNITO_LOCAL_SIGN_IN";

	/**
	 * Property for the address Cognito returns the browser to after signing in
	 * through a provider, such as <code>https://app.example.com/auth/callback</code>.
	 * Required with providers. A path, such as <code>/auth/callback</code>, is on
	 * the application's address the deployer gives behind CloudFront.
	 */
	public static final String PROPERTY_CALLBACK_URL = "callback.url";

	/**
	 * Property for the role, a Cognito group, needed to invite users.
	 */
	public static final String PROPERTY_ADMIN_ROLE = "admin.role";

	/**
	 * Default role needed to invite users.
	 */
	public static final String DEFAULT_ADMIN_ROLE = "admin";

	private String adminRole;

	/**
	 * Settings of sign in, by property name, for each {@link SignInPlugIn}.
	 */
	private Map<String, String> settings;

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
	 * Gathers the settings: the base's file, then each plug in's, then what Java
	 * gives, which wins.
	 *
	 * @param classLoader {@link ClassLoader} holding the files.
	 * @param plugIns     {@link SignInPlugIn} instances.
	 * @param given       Settings Java gives.
	 * @return Settings, by name.
	 */
	static Map<String, String> settings(ClassLoader classLoader, List<SignInPlugIn> plugIns,
			Map<String, String> given) {
		Map<String, String> settings = new HashMap<>(ComponentSettings.read(classLoader, SETTINGS_FILE));
		for (SignInPlugIn plugIn : plugIns) {
			plugIn.getSettingsFile().ifPresent((file) -> settings.putAll(ComponentSettings.read(classLoader, file)));
		}
		settings.putAll(given);
		return settings;
	}

	/**
	 * Obtains a setting, from Java or the settings' files.
	 *
	 * @param name         Name of the setting.
	 * @param defaultValue Value when not set.
	 * @return Value.
	 */
	private String setting(String name, String defaultValue) {
		String value = this.settings.get(name);
		return ((value == null) || value.isBlank()) ? defaultValue : value;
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

		// The settings: the base's file, then each plug in's, then what Java gives, which wins
		List<SignInPlugIn> plugIns = SignInPlugIns.load(mosContext.getClassLoader());
		Map<String, String> given = new HashMap<>();
		for (String name : mosContext.getPropertyNames()) {
			given.put(name, mosContext.getProperty(name));
		}
		this.settings = settings(mosContext.getClassLoader(), plugIns, given);

		// Obtain the configuration
		this.userPoolId = this.setting(PROPERTY_USER_POOL_ID, null);
		this.clientSecretName = this.setting(PROPERTY_CLIENT_SECRET, DEFAULT_CLIENT_SECRET);
		this.issuer = this.setting(PROPERTY_ISSUER, null);
		this.adminRole = this.setting(PROPERTY_ADMIN_ROLE, DEFAULT_ADMIN_ROLE);
		if (this.adminRole.isBlank()) {
			throw new IllegalArgumentException(PROPERTY_ADMIN_ROLE + " must name a role");
		}
		this.providers = SignInPlugIns.providers(plugIns);
		this.domainUrl = this.setting(PROPERTY_DOMAIN_URL, null);
		this.callbackUrl = this.setting(PROPERTY_CALLBACK_URL, null);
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
							provider.getName() + " " + detail + ", issued by " + provider.getName(),
							provider.getLocalSecret(detail));
				}
			}
		}
		if (this.userPoolId == null) {

			// Managed user pool, described from the same settings as the SDK uses
			this.userPool = this.setting(PROPERTY_USER_POOL, CognitoUserPoolDeployment.DEFAULT_USER_POOL);
			String domain = this.setting(PROPERTY_DOMAIN, null);
			if ((this.providers.size() > 0) && (domain == null) && (this.domainUrl == null)) {
				throw new IllegalArgumentException(PROPERTY_DOMAIN + " is needed for sign in providers");
			}
			if ((this.deployment != null) && (this.providers.size() > 0)) {

				// Running locally signs in through a page of the seed users
				List<Object> described = new java.util.ArrayList<>();
				for (SignInProvider provider : this.providers) {
					described.add(Map.of("Name", provider.getName(), "Id", provider.getId(), "Label",
							provider.getLabel(), net.officefloor.cloud.cognito.test.CognitoLocalSignIn.ATTRIBUTES,
							provider.getAttributeMapping().keySet().stream().sorted().toList()));
				}
				this.deployment.getTemplate().localStandIn(net.officefloor.cloud.cognito.test.CognitoLocalSignIn.TYPE,
						net.officefloor.cloud.cognito.test.CognitoLocalSignIn.TYPE,
						Map.of(net.officefloor.cloud.cognito.test.CognitoLocalSignIn.USER_POOL, this.userPool,
								net.officefloor.cloud.cognito.test.CognitoLocalSignIn.CALLBACK_URL, this.callbackUrl,
								net.officefloor.cloud.cognito.test.CognitoLocalSignIn.PROVIDERS, described,
								net.officefloor.cloud.cognito.test.CognitoLocalSignIn.ADMIN_ROLE, this.adminRole));

				// So a seed user may be signed in by a tool, as when attacked while releasing
				this.deployment.getTemplate().signIn("cognito-local-sign-in",
						net.officefloor.cloud.cognito.test.CognitoLocalSignIn.SEED_PATH);
			}
			if ((this.deployment != null) && plugIns.stream().anyMatch(SignInPlugIn::isAdministratorByPassword)) {

				// Running locally shows the codes Cognito emails, such as to reset a password
				this.deployment.getTemplate().localStandIn(net.officefloor.cloud.cognito.test.CognitoLocalMailbox.TYPE,
						net.officefloor.cloud.cognito.test.CognitoLocalMailbox.TYPE,
						Map.of(net.officefloor.cloud.cognito.test.CognitoLocalMailbox.USER_POOL, this.userPool));
			}
			if (this.deployment != null) {
				CognitoUserPoolDeployment.describe(this.deployment.getTemplate(),
						new CognitoUserPoolDeployment.Options(this.userPool).settings(this.settings)
								.plugIns(plugIns, this.callbackUrl, domain).adminRole(this.adminRole)
								.clientSecretName(this.clientSecretName));
			}
			if ((this.domainUrl == null) && (domain != null)) {
				this.domainUrl = "https://" + domain + ".auth.${region}.amazoncognito.com";
			}
		} else {

			// Existing user pool
			this.clientId = this.setting(PROPERTY_CLIENT_ID, null);
			if (this.clientId == null) {
				throw new IllegalArgumentException(PROPERTY_CLIENT_ID + " is needed with " + PROPERTY_USER_POOL_ID);
			}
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

		// Issuer of the tokens: AWS's own, as Cognito names it
		String tokenIssuer = (this.issuer != null) ? this.issuer : CognitoLogin.getAwsIssuer(poolId);

		// Connection to Cognito
		this.connection = (this.connectionOverride != null) ? this.connectionOverride
				: (this.deployment != null) ? CognitoConnect.getConnection(this.deployment)
						: CognitoConnect.getConnection(CognitoLogin.getRegion(poolId));

		// Hosted sign in, for third party providers
		this.hostedLogin = null;
		if (this.providers.size() > 0) {
			String local = System.getenv(LOCAL_SIGN_IN_VARIABLE);
			String domain = ((local != null) && !local.isBlank()) ? local
					: this.domainUrl.replace("${region}", CognitoLogin.getRegion(poolId));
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
		if (this.issuer == null) {
			// Run locally, AWS Emulator names its own address in some releases
			java.util.Optional<java.net.URI> endpoint = client.serviceClientConfiguration().endpointOverride();
			if (endpoint.isPresent()) {
				this.service.localIssuer = CognitoLogin.getEmulatorIssuer(endpoint.get(), poolId);
			}
		}
		this.service.settings = Map.copyOf(this.settings)::get;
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
