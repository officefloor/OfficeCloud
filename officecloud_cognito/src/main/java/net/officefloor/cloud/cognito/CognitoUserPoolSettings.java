package net.officefloor.cloud.cognito;

import java.time.Duration;
import java.util.List;
import java.util.function.Function;

import net.officefloor.cloud.cognito.provider.SignInProvider;
import net.officefloor.cloud.secrets.Secrets;

import software.amazon.awssdk.services.cognitoidentityprovider.model.AliasAttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateIdentityProviderRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolClientRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.EmailSendingAccountType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExplicitAuthFlowsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.OAuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.PreventUserExistenceErrorTypes;
import software.amazon.awssdk.services.cognitoidentityprovider.model.TimeUnitsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolTierType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.VerifiedAttributeType;

/**
 * <p>
 * Settings for the Cognito user pool and its app client, kept in one place so
 * the emulator set up and the deployment use the same ones.
 * <p>
 * The pool is always on the Essentials tier. Sign in errors never reveal
 * whether a user exists. Users may turn on codes from an authenticator app.
 * Passwords follow NIST SP 800-63B: a minimum length,
 * with no rules on the kinds of characters.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoUserPoolSettings {

	/**
	 * Minimum password length.
	 */
	public static final int MINIMUM_PASSWORD_LENGTH = 12;

	/**
	 * Number of earlier passwords a user may not reuse. Available on Essentials.
	 */
	public static final int PASSWORD_HISTORY_SIZE = 5;

	/**
	 * Days a temporary password from an administrator lasts.
	 */
	public static final int TEMPORARY_PASSWORD_DAYS = 7;

	/**
	 * Life of an access token and id token.
	 */
	public static final Duration ACCESS_TOKEN_VALIDITY = Duration.ofHours(1);

	/**
	 * Life of a refresh token. Matches {@link CognitoSessions#SESSION_DURATION}.
	 */
	public static final Duration REFRESH_TOKEN_VALIDITY = CognitoSessions.SESSION_DURATION;

	/**
	 * Minutes a sign in that needs a further step, such as MFA, may take.
	 */
	public static final int AUTH_SESSION_MINUTES = 3;

	/**
	 * Applies the settings every user pool has, whatever way of signing in is
	 * plugged in. Those fixed once a pool exists are here, so adding a plug in
	 * later never needs another pool.
	 *
	 * @param request {@link CreateUserPoolRequest.Builder}.
	 * @return The request.
	 */
	public static CreateUserPoolRequest.Builder userPool(CreateUserPoolRequest.Builder request) {
		return request.userPoolTier(UserPoolTierType.ESSENTIALS)

				// Sign in by user name, or by verified email. Fixed once the pool exists
				.aliasAttributes(AliasAttributeType.EMAIL).autoVerifiedAttributes(VerifiedAttributeType.EMAIL)

				// Cognito sends the emails itself: free, up to 50 a day
				.emailConfiguration((email) -> email.emailSendingAccount(EmailSendingAccountType.COGNITO_DEFAULT))

				// Only the application makes users, unless a plug in lets them sign up
				.adminCreateUserConfig((admin) -> admin.allowAdminCreateUserOnly(true))

				// User names match whatever their case. Fixed once the pool exists
				.usernameConfiguration((username) -> username.caseSensitive(false))

				// Length matters, not the kinds of characters, so the seed users
				// to try the application with are taken whatever way of signing in
				.policies((policies) -> policies.passwordPolicy((password) -> password
						.minimumLength(MINIMUM_PASSWORD_LENGTH).requireLowercase(false).requireUppercase(false)
						.requireNumbers(false).requireSymbols(false)));
	}

	/**
	 * Applies the settings of the user pool, then those of each plug in.
	 *
	 * @param request  {@link CreateUserPoolRequest.Builder}.
	 * @param plugIns  {@link SignInPlugIn} instances.
	 * @param settings Settings of sign in, by property name, or <code>null</code>
	 *                 when not set.
	 * @return The request.
	 */
	public static CreateUserPoolRequest.Builder userPool(CreateUserPoolRequest.Builder request,
			List<SignInPlugIn> plugIns, Function<String, String> settings) {
		userPool(request);
		for (SignInPlugIn plugIn : plugIns) {
			plugIn.userPool(request, settings);
		}
		return request;
	}

	/**
	 * <p>
	 * Sends the user pool's emails, such as codes, invitations and password
	 * resets, through SES, from the application's own address, in place of
	 * Cognito's own email, which is limited to 50 a day.
	 * <p>
	 * SES charges for each email, and its account must be out of the SES sandbox
	 * before Cognito can email users. The identity should be in the same Region as
	 * the user pool, verified, and carry {@link #sesSendingPolicy(String)}, else
	 * Cognito is refused it.
	 *
	 * @param request        {@link CreateUserPoolRequest.Builder}.
	 * @param sesIdentityArn ARN of the verified SES identity, such as the domain.
	 * @param from           From address, at the identity, such as
	 *                       <code>Example &lt;no-reply@example.com&gt;</code>.
	 * @return The same {@link CreateUserPoolRequest.Builder}.
	 */
	public static CreateUserPoolRequest.Builder emailThroughSes(CreateUserPoolRequest.Builder request,
			String sesIdentityArn, String from) {
		return request.emailConfiguration((email) -> email.emailSendingAccount(EmailSendingAccountType.DEVELOPER)
				.sourceArn(sesIdentityArn).from(from));
	}

	/**
	 * Obtains the SES identity's sending policy letting Cognito send the user
	 * pool's emails from it, as AWS needs.
	 *
	 * @param sesIdentityArn ARN of the SES identity.
	 * @return Policy, as JSON.
	 */
	public static String sesSendingPolicy(String sesIdentityArn) {
		return "{\"Version\":\"2012-10-17\",\"Statement\":[{\"Sid\":\"CognitoSendsUserPoolEmail\","
				+ "\"Effect\":\"Allow\",\"Principal\":{\"Service\":\"cognito-idp.amazonaws.com\"},"
				+ "\"Action\":[\"ses:SendEmail\",\"ses:SendRawEmail\"],\"Resource\":\"" + sesIdentityArn + "\"}]}";
	}


	/**
	 * Applies the app client settings.
	 *
	 * @param request {@link CreateUserPoolClientRequest.Builder}.
	 * @return The same {@link CreateUserPoolClientRequest.Builder}.
	 */
	public static CreateUserPoolClientRequest.Builder appClient(CreateUserPoolClientRequest.Builder request) {
		return request

				// Confidential client, with the secret held on the server
				.generateSecret(true)

				// Only the sign in flows the server uses, with each plug in's
				.explicitAuthFlows(ExplicitAuthFlowsType.ALLOW_REFRESH_TOKEN_AUTH)

				// Same error for an unknown user as for a wrong password
				.preventUserExistenceErrors(PreventUserExistenceErrorTypes.ENABLED)

				// Sign out revokes the refresh tokens
				.enableTokenRevocation(true)

				// Token lives
				.accessTokenValidity((int) ACCESS_TOKEN_VALIDITY.toMinutes())
				.idTokenValidity((int) ACCESS_TOKEN_VALIDITY.toMinutes())
				.refreshTokenValidity((int) REFRESH_TOKEN_VALIDITY.toDays())
				.tokenValidityUnits((units) -> units.accessToken(TimeUnitsType.MINUTES)
						.idToken(TimeUnitsType.MINUTES).refreshToken(TimeUnitsType.DAYS))
				.authSessionValidity(AUTH_SESSION_MINUTES);
	}

	/**
	 * Applies the settings of the app client, then those of each plug in, and
	 * signing in through the third parties of the plug ins, such as Google.
	 *
	 * @param request     {@link CreateUserPoolClientRequest.Builder}.
	 * @param callbackUrl Where Cognito returns the browser after a third party
	 *                    sign in. May be <code>null</code> without third parties.
	 * @param plugIns     {@link SignInPlugIn} instances.
	 * @return The request.
	 */
	public static CreateUserPoolClientRequest.Builder appClient(CreateUserPoolClientRequest.Builder request,
			String callbackUrl, List<SignInPlugIn> plugIns) {
		appClient(request);
		for (SignInPlugIn plugIn : plugIns) {
			plugIn.appClient(request);
		}
		List<SignInProvider> providers = SignInPlugIns.providers(plugIns);
		if (providers.isEmpty()) {
			return request;
		}
		return request.allowedOAuthFlowsUserPoolClient(true).allowedOAuthFlows(OAuthFlowType.CODE)
				.allowedOAuthScopes(CognitoHostedLogin.SCOPES.split(" ")).callbackURLs(callbackUrl)
				.supportedIdentityProviders(providers.stream().map(SignInProvider::getName).toList());
	}

	/**
	 * Applies the settings to add a third party provider to the user pool.
	 *
	 * @param request    {@link CreateIdentityProviderRequest.Builder}.
	 * @param userPoolId User pool identifier.
	 * @param provider   {@link SignInProvider}.
	 * @param secrets    {@link Secrets} holding the provider's details.
	 * @return The same {@link CreateIdentityProviderRequest.Builder}.
	 */
	public static CreateIdentityProviderRequest.Builder identityProvider(CreateIdentityProviderRequest.Builder request,
			String userPoolId, SignInProvider provider, Secrets secrets) {
		return request.userPoolId(userPoolId).providerName(provider.getName()).providerType(provider.getProviderType())
				.providerDetails(provider.getProviderDetails(secrets))
				.attributeMapping(provider.getAttributeMapping());
	}

	/**
	 * All access is static.
	 */
	private CognitoUserPoolSettings() {
	}

}
