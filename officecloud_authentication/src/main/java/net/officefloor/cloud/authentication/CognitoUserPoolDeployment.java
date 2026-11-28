package net.officefloor.cloud.authentication;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.officefloor.cloud.authentication.provider.SignInProvider;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.SdkProperties;
import net.officefloor.cloud.secrets.Secret;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolClientRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolRequest;

/**
 * <p>
 * Describes the Cognito user pool, app client, administrator group, domain and
 * third party providers in the {@link CloudFormationTemplate}, from the same
 * {@link CognitoUserPoolSettings} the AWS SDK uses.
 * <p>
 * What CloudFormation cannot do is done once the stack exists: authenticator
 * app MFA is turned on, the app client's secret is copied into the secrets, and
 * each provider is given its details from the secrets, as CloudFormation does
 * not allow secure strings there.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoUserPoolDeployment {

	/**
	 * Default name of the user pool.
	 */
	public static final String DEFAULT_USER_POOL = "officecloud";

	/**
	 * Placeholder for a provider's secret details in the template, replaced from
	 * the secrets once the stack exists.
	 */
	public static final String SET_AFTER_DEPLOYMENT = "set-after-deployment";

	/**
	 * What to describe.
	 */
	public static class Options {

		private final String userPool;

		private boolean isSignUp = false;

		private List<SignInProvider> providers = List.of();

		private String callbackUrl = null;

		private String domain = null;

		private String adminRole = CognitoLoginManagedObjectSource.DEFAULT_ADMIN_ROLE;

		private String clientSecretName = CognitoLoginManagedObjectSource.DEFAULT_CLIENT_SECRET;

		/**
		 * Instantiate.
		 *
		 * @param userPool Name of the user pool.
		 */
		public Options(String userPool) {
			this.userPool = userPool;
		}

		public Options signUp(boolean isSignUp) {
			this.isSignUp = isSignUp;
			return this;
		}

		public Options providers(List<SignInProvider> providers, String callbackUrl, String domain) {
			this.providers = List.copyOf(providers);
			this.callbackUrl = callbackUrl;
			this.domain = domain;
			return this;
		}

		public Options adminRole(String adminRole) {
			this.adminRole = adminRole;
			return this;
		}

		public Options clientSecretName(String clientSecretName) {
			this.clientSecretName = clientSecretName;
			return this;
		}
	}

	/**
	 * Obtains the setting holding the user pool id.
	 *
	 * @param userPool Name of the user pool.
	 * @return Name of the setting.
	 */
	public static String userPoolIdSetting(String userPool) {
		return "officecloud.cognito." + userPool + ".user.pool.id";
	}

	/**
	 * Obtains the setting holding the app client id.
	 *
	 * @param userPool Name of the user pool.
	 * @return Name of the setting.
	 */
	public static String clientIdSetting(String userPool) {
		return "officecloud.cognito." + userPool + ".client.id";
	}

	/**
	 * Obtains the logical id of the user pool.
	 *
	 * @param userPool Name of the user pool.
	 * @return Logical id.
	 */
	public static String userPoolLogicalId(String userPool) {
		return CloudFormationTemplate.logicalId("UserPool", userPool);
	}

	/**
	 * Describes the user pool.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param options  {@link Options}.
	 */
	public static void describe(CloudFormationTemplate template, Options options) {
		String name = options.userPool;
		String poolId = userPoolLogicalId(name);
		Object poolRef = CloudFormationTemplate.ref(poolId);

		// User pool, on Essentials, with MFA turned on after
		template.addResource(poolId, "AWS::Cognito::UserPool", SdkProperties.of(
				CognitoUserPoolSettings.userPool(CreateUserPoolRequest.builder().poolName(name), options.isSignUp)
						.build(),
				Map.of("PoolName", "UserPoolName"), Set.of()));

		// Third party providers, with their secret details set after
		List<String> providerIds = new ArrayList<>();
		for (SignInProvider provider : options.providers) {
			String providerId = CloudFormationTemplate.logicalId("UserPoolProvider" + poolId, provider.getId());
			Map<String, Object> details = new java.util.LinkedHashMap<>(
					provider.getProviderDetails((secretName) -> new Secret(secretName, SET_AFTER_DEPLOYMENT)));
			Map<String, Object> properties = new java.util.LinkedHashMap<>();
			properties.put("UserPoolId", poolRef);
			properties.put("ProviderName", provider.getName());
			properties.put("ProviderType", provider.getProviderType().toString());
			properties.put("ProviderDetails", details);
			properties.put("AttributeMapping", provider.getAttributeMapping());
			template.addResource(providerId, "AWS::Cognito::UserPoolIdentityProvider", properties);
			providerIds.add(providerId);
		}
		if (!options.providers.isEmpty()) {
			if ((options.domain == null) || options.domain.isBlank()) {
				throw new IllegalArgumentException("Sign in providers need a domain for the user pool");
			}
			template.addResource(CloudFormationTemplate.logicalId("UserPoolDomain", name),
					"AWS::Cognito::UserPoolDomain", Map.of("UserPoolId", poolRef, "Domain", options.domain));
		}

		// App client, with its secret
		String clientId = CloudFormationTemplate.logicalId("UserPoolClient", name);
		Map<String, Object> client = new java.util.LinkedHashMap<>();
		client.put("UserPoolId", poolRef);
		client.putAll(SdkProperties.of(
				CognitoUserPoolSettings.appClient(CreateUserPoolClientRequest.builder().clientName(name),
						options.callbackUrl, options.providers).build(),
				Map.of(), Set.of("UserPoolId")));
		CloudFormationTemplate.Resource clientResource = template.addResource(clientId,
				"AWS::Cognito::UserPoolClient", client);
		for (String providerId : providerIds) {
			clientResource.dependsOn(providerId);
		}

		// Administrator role
		template.addResource(CloudFormationTemplate.logicalId("UserPoolGroup" + poolId, options.adminRole),
				"AWS::Cognito::UserPoolGroup", Map.of("UserPoolId", poolRef, "GroupName", options.adminRole));

		// Running application's ids, and its least access
		template.setting(userPoolIdSetting(name), poolRef);
		template.setting(clientIdSetting(name), CloudFormationTemplate.ref(clientId));
		template.allow(List.of("cognito-idp:AdminCreateUser"), CloudFormationTemplate.getAtt(poolId, "Arn"));

		// Secret copied from the app client once it exists
		template.requireSecret(options.clientSecretName, CloudFormationTemplate.SecretSource.AFTER_DEPLOYMENT,
				"Secret of the " + name + " app client, copied from Cognito");

		// Once the stack exists
		template.afterDeployment("cognito-after:" + name, (context) -> afterDeployment(context, options));
	}

	/**
	 * Does what CloudFormation cannot. Safe to run again.
	 *
	 * @param context {@link AfterDeploymentContext}.
	 * @param options {@link Options}.
	 */
	private static void afterDeployment(AfterDeploymentContext context, Options options) {
		String poolId = context.getSetting(userPoolIdSetting(options.userPool));
		String clientId = context.getSetting(clientIdSetting(options.userPool));
		try (CognitoIdentityProviderClient cognito = context
				.configure(CognitoIdentityProviderClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()))
				.build()) {

			// Authenticator app MFA, which the template cannot turn on
			cognito.setUserPoolMfaConfig((request) -> CognitoUserPoolSettings.mfa(request, poolId));

			// App client secret into the secrets
			String clientSecret = cognito
					.describeUserPoolClient((request) -> request.userPoolId(poolId).clientId(clientId))
					.userPoolClient().clientSecret();
			context.writeSecret(options.clientSecretName, clientSecret);

			// Provider secret details from the secrets, keeping the details Cognito
			// filled in itself, such as an OpenID Connect provider's addresses
			for (SignInProvider provider : options.providers) {
				Map<String, String> details = new java.util.LinkedHashMap<>(cognito
						.describeIdentityProvider((request) -> request.userPoolId(poolId).providerName(provider.getName()))
						.identityProvider().providerDetails());
				for (String detail : provider.getSecretDetails()) {
					details.put(detail, context.readSecret(provider.getSecretName(detail)));
				}
				cognito.updateIdentityProvider((request) -> request.userPoolId(poolId)
						.providerName(provider.getName()).providerDetails(details));
			}
		}
	}

	/**
	 * All access is static.
	 */
	private CognitoUserPoolDeployment() {
	}

}
