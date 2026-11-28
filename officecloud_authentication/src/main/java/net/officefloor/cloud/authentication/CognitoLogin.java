package net.officefloor.cloud.authentication;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import net.officefloor.cloud.authentication.provider.SignInProvider;
import net.officefloor.cloud.secrets.Secrets;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthenticationResultType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ChallengeNameType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CodeMismatchException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.EnableSoftwareTokenMfaException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExpiredCodeException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidParameterException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.PasswordResetRequiredException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.RespondToAuthChallengeResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotConfirmedException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.VerifySoftwareTokenResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.VerifySoftwareTokenResponseType;

/**
 * <p>
 * Signs users in with Cognito.
 * <p>
 * Inject into OfficeFloor functions, provided by
 * {@link CognitoLoginManagedObjectSource}. The app client secret is read from
 * {@link Secrets}.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLogin {

	/**
	 * Message for a failed sign in. The same for an unknown user and a wrong
	 * password, so it does not reveal which users exist.
	 */
	public static final String INCORRECT_LOGIN = "Incorrect user name or password";

	/**
	 * Message when the sign in took too long and must start again.
	 */
	public static final String SIGN_IN_EXPIRED = "Sign in has expired, please sign in again";

	/**
	 * Cognito details shared by all {@link CognitoLogin} instances.
	 */
	static class Service {

		final CognitoIdentityProviderClient client;

		final String userPoolId;

		final String clientId;

		final String clientSecretName;

		final String issuer;

		final List<SignInProvider> providers;

		final CognitoHostedLogin hostedLogin;

		String mfaIssuer = "OfficeCloud";

		Service(CognitoIdentityProviderClient client, String userPoolId, String clientId, String clientSecretName,
				String issuer) {
			this(client, userPoolId, clientId, clientSecretName, issuer, List.of(), null);
		}

		Service(CognitoIdentityProviderClient client, String userPoolId, String clientId, String clientSecretName,
				String issuer, List<SignInProvider> providers, CognitoHostedLogin hostedLogin) {
			this.client = client;
			this.userPoolId = userPoolId;
			this.clientId = clientId;
			this.clientSecretName = clientSecretName;
			this.issuer = issuer;
			this.providers = List.copyOf(providers);
			this.hostedLogin = hostedLogin;
		}
	}

	/**
	 * Obtains the issuer for the user pool on AWS.
	 *
	 * @param userPoolId User pool identifier, such as
	 *                   <code>us-east-1_abc123</code>.
	 * @return Issuer.
	 */
	public static String getAwsIssuer(String userPoolId) {
		return "https://cognito-idp." + getRegion(userPoolId) + ".amazonaws.com/" + userPoolId;
	}

	/**
	 * Obtains the Region from the user pool identifier.
	 *
	 * @param userPoolId User pool identifier, such as
	 *                   <code>us-east-1_abc123</code>.
	 * @return Region, such as <code>us-east-1</code>.
	 */
	public static String getRegion(String userPoolId) {
		int separator = userPoolId.indexOf('_');
		if (separator <= 0) {
			throw new IllegalArgumentException("User pool identifier '" + userPoolId + "' does not start with a Region");
		}
		return userPoolId.substring(0, separator);
	}

	/**
	 * Calculates the secret hash Cognito requires for a client with a secret.
	 *
	 * @param username     User name.
	 * @param clientId     Client identifier.
	 * @param clientSecret Client secret.
	 * @return Secret hash.
	 */
	public static String secretHash(String username, String clientId, String clientSecret) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(clientSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return Base64.getEncoder()
					.encodeToString(mac.doFinal((username + clientId).getBytes(StandardCharsets.UTF_8)));
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to calculate Cognito secret hash", ex);
		}
	}

	/**
	 * {@link Service}.
	 */
	private final Service service;

	/**
	 * {@link Secrets}.
	 */
	private final Secrets secrets;

	/**
	 * Instantiate.
	 *
	 * @param service {@link Service}.
	 * @param secrets {@link Secrets}.
	 */
	CognitoLogin(Service service, Secrets secrets) {
		this.service = service;
		this.secrets = secrets;
	}

	/**
	 * Obtains the user pool identifier.
	 *
	 * @return User pool identifier.
	 */
	public String getUserPoolId() {
		return this.service.userPoolId;
	}

	/**
	 * Obtains the client identifier.
	 *
	 * @return Client identifier.
	 */
	public String getClientId() {
		return this.service.clientId;
	}

	/**
	 * Obtains the issuer of the tokens.
	 *
	 * @return Issuer.
	 */
	public String getIssuer() {
		return this.service.issuer;
	}

	/**
	 * Result of the first step of signing in with a user name and password:
	 * either the tokens, or a request for an authenticator code.
	 */
	public static class LoginStep {

		private final LoginTokens tokens;

		private final String username;

		private final String mfaSession;

		private LoginStep(LoginTokens tokens, String username, String mfaSession) {
			this.tokens = tokens;
			this.username = username;
			this.mfaSession = mfaSession;
		}

		/**
		 * Indicates if an authenticator code is needed to finish signing in.
		 *
		 * @return <code>true</code> if an authenticator code is needed.
		 */
		public boolean isMfaRequired() {
			return this.tokens == null;
		}

		/**
		 * Obtains the tokens, when signed in.
		 *
		 * @return {@link LoginTokens}, or <code>null</code> if an authenticator code
		 *         is needed.
		 */
		public LoginTokens getTokens() {
			return this.tokens;
		}

		/**
		 * Obtains the user name Cognito knows the user by.
		 *
		 * @return User name.
		 */
		public String getUsername() {
			return this.username;
		}

		/**
		 * Obtains Cognito's session for answering with the authenticator code.
		 *
		 * @return Cognito's session, or <code>null</code> if signed in.
		 */
		public String getMfaSession() {
			return this.mfaSession;
		}

		@Override
		public String toString() {
			return "LoginStep[" + (this.isMfaRequired() ? "mfa" : "signed in") + ", ****]";
		}
	}

	/**
	 * Signs in with a user name and password, when the user has no
	 * authenticator. Use {@link #signIn(String, String)} to also support users
	 * with an authenticator.
	 *
	 * @param username User name.
	 * @param password Password.
	 * @return {@link LoginTokens}.
	 * @throws LoginFailedException If unable to sign in, or an authenticator code
	 *                              is needed.
	 */
	public LoginTokens login(String username, String password) throws LoginFailedException {
		LoginStep step = this.signIn(username, password);
		if (step.isMfaRequired()) {
			throw new LoginFailedException("Sign in needs an authenticator code", null);
		}
		return step.getTokens();
	}

	/**
	 * Starts signing in with a user name and password.
	 *
	 * @param username User name.
	 * @param password Password.
	 * @return {@link LoginStep}.
	 * @throws LoginFailedException If unable to sign in.
	 */
	public LoginStep signIn(String username, String password) throws LoginFailedException {
		String clientSecret = this.clientSecret();
		InitiateAuthResponse response;
		try {
			response = this.service.client.initiateAuth((request) -> request.clientId(this.service.clientId)
					.authFlow(AuthFlowType.USER_PASSWORD_AUTH)
					.authParameters(Map.of("USERNAME", username, "PASSWORD", password, "SECRET_HASH",
							secretHash(username, this.service.clientId, clientSecret))));
		} catch (NotAuthorizedException | UserNotFoundException ex) {
			throw new LoginFailedException(INCORRECT_LOGIN, ex);
		} catch (UserNotConfirmedException ex) {
			throw new LoginFailedException("User is not confirmed", ex);
		} catch (PasswordResetRequiredException ex) {
			throw new LoginFailedException("Password must be reset", ex);
		}

		// Signed in
		if (response.authenticationResult() != null) {
			return new LoginStep(toTokens(response.authenticationResult()), username, null);
		}

		// Authenticator code needed
		if (response.challengeName() == ChallengeNameType.SOFTWARE_TOKEN_MFA) {
			String cognitoUsername = response.challengeParameters().getOrDefault("USERNAME", username);
			return new LoginStep(null, cognitoUsername, response.session());
		}

		// Further steps, such as a new password, are not yet supported
		throw new LoginFailedException(
				"Sign in needs a further step not yet supported: " + response.challengeNameAsString(), null);
	}

	/**
	 * Finishes signing in with the code from the user's authenticator app.
	 *
	 * @param username   User name from the {@link LoginStep}.
	 * @param mfaSession Cognito's session from the {@link LoginStep}.
	 * @param code       Code from the authenticator app.
	 * @return {@link LoginTokens}.
	 * @throws MfaCodeException     If the code is wrong. The user may try again.
	 * @throws LoginFailedException If the sign in has expired.
	 */
	public LoginTokens respondToMfa(String username, String mfaSession, String code) throws LoginFailedException {
		String clientSecret = this.clientSecret();
		RespondToAuthChallengeResponse response;
		try {
			response = this.service.client.respondToAuthChallenge((request) -> request
					.clientId(this.service.clientId).challengeName(ChallengeNameType.SOFTWARE_TOKEN_MFA)
					.session(mfaSession).challengeResponses(Map.of("USERNAME", username, "SOFTWARE_TOKEN_MFA_CODE",
							code, "SECRET_HASH", secretHash(username, this.service.clientId, clientSecret))));
		} catch (CodeMismatchException | ExpiredCodeException | InvalidParameterException ex) {
			// Wrong, or already used (try the next code)
			throw new MfaCodeException(ex);
		} catch (NotAuthorizedException ex) {
			throw new LoginFailedException(SIGN_IN_EXPIRED, ex);
		}
		if (response.authenticationResult() == null) {
			throw new LoginFailedException(
					"Sign in needs a further step not yet supported: " + response.challengeNameAsString(), null);
		}
		return toTokens(response.authenticationResult());
	}

	/**
	 * Starts setting up an authenticator app for the signed in user.
	 *
	 * @param accessToken Access token of the user.
	 * @return Secret to enter into the authenticator app, in base32.
	 */
	public String associateSoftwareToken(String accessToken) {
		return this.service.client.associateSoftwareToken((request) -> request.accessToken(accessToken))
				.secretCode();
	}

	/**
	 * Finishes setting up an authenticator app, with a code it shows, and turns
	 * on asking for its code at sign in.
	 *
	 * @param accessToken Access token of the user.
	 * @param code        Code from the authenticator app.
	 * @throws MfaCodeException If the code is wrong.
	 */
	public void verifySoftwareToken(String accessToken, String code) throws MfaCodeException {
		VerifySoftwareTokenResponse response;
		try {
			response = this.service.client.verifySoftwareToken((request) -> request.accessToken(accessToken)
					.userCode(code).friendlyDeviceName("Authenticator"));
		} catch (CodeMismatchException | EnableSoftwareTokenMfaException | InvalidParameterException ex) {
			throw new MfaCodeException(ex);
		}
		if (response.status() != VerifySoftwareTokenResponseType.SUCCESS) {
			throw new MfaCodeException(null);
		}
		this.service.client.setUserMFAPreference((request) -> request.accessToken(accessToken)
				.softwareTokenMfaSettings((settings) -> settings.enabled(true).preferredMfa(true)));
	}

	/**
	 * Stops asking for an authenticator code at sign in.
	 *
	 * @param accessToken Access token of the user.
	 */
	public void disableSoftwareToken(String accessToken) {
		this.service.client.setUserMFAPreference((request) -> request.accessToken(accessToken)
				.softwareTokenMfaSettings((settings) -> settings.enabled(false).preferredMfa(false)));
	}

	/**
	 * Indicates whether an authenticator code is asked for at sign in.
	 *
	 * @param accessToken Access token of the user.
	 * @return <code>true</code> if an authenticator code is asked for.
	 */
	public boolean isSoftwareTokenEnabled(String accessToken) {
		GetUserResponse user = this.service.client.getUser((request) -> request.accessToken(accessToken));
		return user.hasUserMFASettingList()
				&& user.userMFASettingList().contains(ChallengeNameType.SOFTWARE_TOKEN_MFA.toString());
	}

	/**
	 * Revokes a refresh token, and the access tokens issued with it, without
	 * signing the user out elsewhere.
	 *
	 * @param refreshToken Refresh token.
	 */
	public void revoke(String refreshToken) {
		String clientSecret = this.clientSecret();
		this.service.client.revokeToken((request) -> request.clientId(this.service.clientId)
				.clientSecret(clientSecret).token(refreshToken));
	}

	/**
	 * Obtains the name shown for this application in authenticator apps.
	 *
	 * @return Name shown in authenticator apps.
	 */
	public String getMfaIssuer() {
		return this.service.mfaIssuer;
	}

	/**
	 * Obtains the third party providers users may sign in through.
	 *
	 * @return {@link SignInProvider} instances.
	 */
	public List<SignInProvider> getSignInProviders() {
		return this.service.providers;
	}

	/**
	 * Obtains a third party provider by its identifier.
	 *
	 * @param providerId Identifier, such as <code>google</code>.
	 * @return {@link SignInProvider}, or empty if not one users may sign in
	 *         through.
	 */
	public Optional<SignInProvider> getSignInProvider(String providerId) {
		for (SignInProvider provider : this.service.providers) {
			if (provider.getId().equals(providerId)) {
				return Optional.of(provider);
			}
		}
		return Optional.empty();
	}

	/**
	 * Obtains the address to send the browser to, to sign in through a third
	 * party provider.
	 *
	 * @param provider      {@link SignInProvider}.
	 * @param state         Random value returned unchanged with the code.
	 * @param codeChallenge PKCE code challenge, made with SHA 256.
	 * @return Address to send the browser to.
	 */
	public String getAuthorizeUrl(SignInProvider provider, String state, String codeChallenge) {
		return this.hostedLogin().authorizeUrl(provider.getName(), state, codeChallenge);
	}

	/**
	 * Exchanges the code the browser returned with, after signing in through a
	 * third party provider, for tokens.
	 *
	 * @param code         Code.
	 * @param codeVerifier PKCE code verifier.
	 * @return {@link LoginTokens}.
	 * @throws LoginFailedException If the code is refused.
	 */
	public LoginTokens exchangeCode(String code, String codeVerifier) throws LoginFailedException {
		return this.hostedLogin().exchange(code, codeVerifier, this.clientSecret());
	}

	/**
	 * Obtains the {@link CognitoHostedLogin}.
	 *
	 * @return {@link CognitoHostedLogin}.
	 */
	private CognitoHostedLogin hostedLogin() {
		if (this.service.hostedLogin == null) {
			throw new IllegalStateException("No third party sign in providers are configured");
		}
		return this.service.hostedLogin;
	}

	/**
	 * Obtains new tokens with a refresh token.
	 *
	 * @param refreshToken Refresh token.
	 * @return {@link LoginTokens}.
	 * @throws LoginFailedException If the refresh token is no longer valid.
	 */
	public LoginTokens refresh(String refreshToken) throws LoginFailedException {
		String clientSecret = this.clientSecret();
		try {
			return toTokens(this.service.client.getTokensFromRefreshToken((request) -> request
					.clientId(this.service.clientId).clientSecret(clientSecret).refreshToken(refreshToken))
					.authenticationResult());
		} catch (NotAuthorizedException ex) {
			throw new LoginFailedException("Sign in has expired", ex);
		}
	}

	/**
	 * <p>
	 * Signs the user out of every session. Refresh tokens stop working.
	 * <p>
	 * An access token already issued stays valid with any service that checks
	 * it by signature, until it expires.
	 *
	 * @param accessToken Access token of the user.
	 * @throws LoginFailedException If the access token is not valid.
	 */
	public void logout(String accessToken) throws LoginFailedException {
		try {
			this.service.client.globalSignOut((request) -> request.accessToken(accessToken));
		} catch (NotAuthorizedException ex) {
			throw new LoginFailedException("Not signed in", ex);
		}
	}

	/**
	 * <p>
	 * Checks the claims are of an access token for this user pool and client,
	 * and obtains the user's roles.
	 * <p>
	 * Without this check, an ID token, or a token for another client of the same
	 * pool, would be accepted.
	 *
	 * @param claims {@link CognitoClaims}.
	 * @return Roles of the user, being their Cognito groups.
	 * @throws IllegalArgumentException If the claims are not acceptable.
	 */
	public List<String> checkClaims(CognitoClaims claims) throws IllegalArgumentException {
		if (!this.service.issuer.equals(claims.getIssuer())) {
			throw new IllegalArgumentException("Token is not from this user pool");
		}
		if (!CognitoClaims.ACCESS_TOKEN_USE.equals(claims.getTokenUse())) {
			throw new IllegalArgumentException("Token is not an access token");
		}
		if (!this.service.clientId.equals(claims.getClientId())) {
			throw new IllegalArgumentException("Token is not for this client");
		}
		return claims.getGroups();
	}

	/**
	 * Obtains the client secret.
	 *
	 * @return Client secret.
	 */
	private String clientSecret() {
		return this.secrets.getSecret(this.service.clientSecretName).reveal();
	}

	/**
	 * Converts to {@link LoginTokens}.
	 *
	 * @param result {@link AuthenticationResultType}.
	 * @return {@link LoginTokens}.
	 */
	private static LoginTokens toTokens(AuthenticationResultType result) {
		return new LoginTokens(result.accessToken(), result.idToken(), result.refreshToken(),
				(result.expiresIn() == null) ? 0 : result.expiresIn());
	}

	@Override
	public String toString() {
		return "CognitoLogin[" + this.service.userPoolId + "]";
	}

}
