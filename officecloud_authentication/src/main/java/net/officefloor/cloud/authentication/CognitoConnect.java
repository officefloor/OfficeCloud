package net.officefloor.cloud.authentication;

import java.util.function.Supplier;

import javax.net.ssl.SSLContext;

import net.officefloor.cloud.cloudformation.AwsDeployment;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;

/**
 * Connects to Cognito.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoConnect {

	/**
	 * Connection to Cognito.
	 */
	public static class Connection {

		/**
		 * Factory for the {@link CognitoIdentityProviderClient}.
		 */
		private final Supplier<CognitoIdentityProviderClient> clientFactory;

		/**
		 * {@link SSLContext} to read the signing keys.
		 */
		private final SSLContext sslContext;

		/**
		 * {@link CognitoHostedLogin.Factory}.
		 */
		private final CognitoHostedLogin.Factory hostedLoginFactory;

		/**
		 * Instantiate.
		 *
		 * @param clientFactory Factory for the
		 *                      {@link CognitoIdentityProviderClient}.
		 * @param sslContext    {@link SSLContext} to read the signing keys.
		 */
		public Connection(Supplier<CognitoIdentityProviderClient> clientFactory, SSLContext sslContext) {
			this(clientFactory, sslContext, CognitoHostedLoginImpl::new);
		}

		/**
		 * Instantiate.
		 *
		 * @param clientFactory      Factory for the
		 *                           {@link CognitoIdentityProviderClient}.
		 * @param sslContext         {@link SSLContext} to read the signing keys.
		 * @param hostedLoginFactory {@link CognitoHostedLogin.Factory}, to sign in
		 *                           through third parties.
		 */
		public Connection(Supplier<CognitoIdentityProviderClient> clientFactory, SSLContext sslContext,
				CognitoHostedLogin.Factory hostedLoginFactory) {
			this.clientFactory = clientFactory;
			this.sslContext = sslContext;
			this.hostedLoginFactory = hostedLoginFactory;
		}

		/**
		 * Obtains the {@link CognitoHostedLogin.Factory}.
		 *
		 * @return {@link CognitoHostedLogin.Factory}.
		 */
		public CognitoHostedLogin.Factory getHostedLoginFactory() {
			return this.hostedLoginFactory;
		}

		/**
		 * Obtains the factory for the {@link CognitoIdentityProviderClient}.
		 *
		 * @return Factory for the {@link CognitoIdentityProviderClient}.
		 */
		public Supplier<CognitoIdentityProviderClient> getClientFactory() {
			return this.clientFactory;
		}

		/**
		 * Obtains the {@link SSLContext} to read the signing keys.
		 *
		 * @return {@link SSLContext}.
		 */
		public SSLContext getSslContext() {
			return this.sslContext;
		}
	}

	/**
	 * Override of the {@link Connection}, for testing.
	 */
	private static final ThreadLocal<Connection> override = new ThreadLocal<>();

	/**
	 * <p>
	 * Overrides the {@link Connection}, for the current thread.
	 * <p>
	 * This is for testing, such as connecting to AWS Emulator.
	 *
	 * @param connection {@link Connection}. <code>null</code> to clear the
	 *                   override.
	 */
	public static void setConnection(Connection connection) {
		if (connection != null) {
			override.set(connection);
		} else {
			override.remove();
		}
	}

	/**
	 * Obtains the override of the {@link Connection}, as set for the current
	 * thread.
	 *
	 * @return Override, or <code>null</code> if none.
	 */
	public static Connection getOverride() {
		return override.get();
	}

	/**
	 * Obtains the {@link Connection} for a deployment, such as AWS Emulator.
	 *
	 * @param deployment {@link AwsDeployment}.
	 * @return {@link Connection}.
	 * @throws Exception If fails to obtain the default {@link SSLContext}.
	 */
	public static Connection getConnection(AwsDeployment deployment) throws Exception {
		return new Connection(() -> deployment
				.configure(CognitoIdentityProviderClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()))
				.build(), SSLContext.getDefault());
	}

	/**
	 * Obtains the {@link Connection}.
	 *
	 * @param region Region of the user pool.
	 * @return {@link Connection}.
	 * @throws Exception If fails to obtain the default {@link SSLContext}.
	 */
	public static Connection getConnection(String region) throws Exception {
		Connection connection = override.get();
		if (connection != null) {
			return connection;
		}

		// Default uses the user pool's Region and the standard credential chain
		return new Connection(() -> CognitoIdentityProviderClient.builder().region(Region.of(region))
				.httpClientBuilder(UrlConnectionHttpClient.builder()).build(), SSLContext.getDefault());
	}

	/**
	 * All access via static methods.
	 */
	private CognitoConnect() {
	}

}
