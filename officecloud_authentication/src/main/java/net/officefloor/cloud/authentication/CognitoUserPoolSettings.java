package net.officefloor.cloud.authentication;

import java.time.Duration;
import java.util.List;

import net.officefloor.cloud.authentication.provider.SignInProvider;
import net.officefloor.cloud.secrets.Secrets;

import software.amazon.awssdk.services.cognitoidentityprovider.model.AccountRecoverySettingType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AliasAttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateIdentityProviderRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolClientRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.EmailSendingAccountType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExplicitAuthFlowsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.OAuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.PreventUserExistenceErrorTypes;
import software.amazon.awssdk.services.cognitoidentityprovider.model.RecoveryOptionNameType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.SetUserPoolMfaConfigRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.TimeUnitsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolMfaType;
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
	 * Applies the user pool settings.
	 *
	 * @param request {@link CreateUserPoolRequest.Builder}.
	 * @return The same {@link CreateUserPoolRequest.Builder}.
	 */
	public static CreateUserPoolRequest.Builder userPool(CreateUserPoolRequest.Builder request) {
		return userPool(request, false);
	}

	/**
	 * Applies the user pool settings.
	 *
	 * @param request    {@link CreateUserPoolRequest.Builder}.
	 * @param isSignUp   Whether users may sign themselves up. Off by default, so
	 *                   users are invited by the application.
	 * @return The same {@link CreateUserPoolRequest.Builder}.
	 */
	public static CreateUserPoolRequest.Builder userPool(CreateUserPoolRequest.Builder request, boolean isSignUp) {
		return request.userPoolTier(UserPoolTierType.ESSENTIALS)

				// Sign in by user name, or by verified email. Fixed once the pool exists
				.aliasAttributes(AliasAttributeType.EMAIL).autoVerifiedAttributes(VerifiedAttributeType.EMAIL)

				// Cognito sends the emails itself: free, up to 50 a day
				.emailConfiguration((email) -> email.emailSendingAccount(EmailSendingAccountType.COGNITO_DEFAULT))

				// Length matters, not the kinds of characters
				.policies((policies) -> policies.passwordPolicy((password) -> password
						.minimumLength(MINIMUM_PASSWORD_LENGTH).requireLowercase(false).requireUppercase(false)
						.requireNumbers(false).requireSymbols(false)
						.temporaryPasswordValidityDays(TEMPORARY_PASSWORD_DAYS)
						.passwordHistorySize(PASSWORD_HISTORY_SIZE)))

				// Users are invited by the application, unless they may sign up
				.adminCreateUserConfig((admin) -> admin.allowAdminCreateUserOnly(!isSignUp))

				// User names match whatever their case
				.usernameConfiguration((username) -> username.caseSensitive(false))

				// Recover an account by verified email only, never by text message
				.accountRecoverySetting(AccountRecoverySettingType.builder()
						.recoveryMechanisms((mechanism) -> mechanism.name(RecoveryOptionNameType.VERIFIED_EMAIL)
								.priority(1))
						.build());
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
	 * <p>
	 * Applies the MFA settings, once the user pool exists: each user may turn on
	 * codes from an authenticator app.
	 * <p>
	 * Authenticator apps only. Text message codes cost money and can be
	 * intercepted. Email codes need SES set up.
	 *
	 * @param request    {@link SetUserPoolMfaConfigRequest.Builder}.
	 * @param userPoolId User pool identifier.
	 * @return The same {@link SetUserPoolMfaConfigRequest.Builder}.
	 */
	public static SetUserPoolMfaConfigRequest.Builder mfa(SetUserPoolMfaConfigRequest.Builder request,
			String userPoolId) {
		return request.userPoolId(userPoolId).mfaConfiguration(UserPoolMfaType.OPTIONAL)
				.softwareTokenMfaConfiguration((totp) -> totp.enabled(true));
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

				// Only the sign in flows the server uses
				.explicitAuthFlows(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH,
						ExplicitAuthFlowsType.ALLOW_REFRESH_TOKEN_AUTH)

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
	 * Applies the app client settings, with sign in through third party
	 * providers. Cognito's hosted sign in uses the authorization code flow, which
	 * the server completes with the client secret.
	 *
	 * @param request     {@link CreateUserPoolClientRequest.Builder}.
	 * @param callbackUrl Address Cognito returns the browser to, such as
	 *                    <code>https://app.example.com/auth/callback</code>.
	 * @param providers   {@link SignInProvider} instances.
	 * @return The same {@link CreateUserPoolClientRequest.Builder}.
	 */
	public static CreateUserPoolClientRequest.Builder appClient(CreateUserPoolClientRequest.Builder request,
			String callbackUrl, List<SignInProvider> providers) {
		appClient(request);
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
