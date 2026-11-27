package net.officefloor.cloud.authentication;

import java.net.http.HttpClient;
import java.time.Duration;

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

	private String userPoolId;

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
		if (this.issuer == null) {
			this.issuer = CognitoLogin.getAwsIssuer(this.userPoolId);
		}

		// Capture the connection (start may be on another thread)
		this.connection = CognitoConnect.getConnection(CognitoLogin.getRegion(this.userPoolId));

		// Load the meta-data
		context.setObjectClass(CognitoLogin.class);
		context.setManagedObjectClass(CognitoLoginManagedObject.class);
		context.addDependency(Dependencies.SECRETS, Secrets.class);
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Create the shared Cognito details
		CognitoIdentityProviderClient client = this.connection.getClientFactory().get();
		HttpClient http = HttpClient.newBuilder().sslContext(this.connection.getSslContext())
				.connectTimeout(Duration.ofSeconds(10)).build();
		this.service = new CognitoLogin.Service(client, this.userPoolId, this.clientId, this.clientSecretName,
				this.issuer, http);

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
