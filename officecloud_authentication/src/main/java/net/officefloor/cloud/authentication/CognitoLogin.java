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
import net.officefloor.web.security.HttpAccessControl;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AliasExistsException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthenticationResultType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ChallengeNameType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CodeDeliveryDetailsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CodeMismatchException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.DeliveryMediumType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.EnableSoftwareTokenMfaException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExpiredCodeException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InitiateAuthResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidParameterException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.InvalidPasswordException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.NotAuthorizedException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.PasswordHistoryPolicyViolationException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.PasswordResetRequiredException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.RespondToAuthChallengeResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.SignUpResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotConfirmedException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UsernameExistsException;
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
	 * Message for a wrong code, or an unknown user, when confirming a sign up or
	 * resetting a password. The same for both, so it does not reveal who has an
	 * account.
	 */
	public static final String INCORRECT_CODE_OR_USER = "Incorrect code or user name";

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

		/**
		 * Issuer also accepted when run locally against AWS Emulator, which names
		 * its own address in some releases and AWS's issuer in others, or
		 * <code>null</code> on AWS.
		 */
		String localIssuer = null;

		String mfaIssuer = "OfficeCloud";

		boolean isSignUpEnabled = false;

		String adminRole = CognitoLoginManagedObjectSource.DEFAULT_ADMIN_ROLE;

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
	 * Obtains the issuer of AWS Emulator's own tokens, in releases naming its own
	 * address: <code>127.0.0.1</code>, even when reached as
	 * <code>localhost</code>, as a function run locally reaches it.
	 *
	 * @param endpoint   Endpoint of the emulator.
	 * @param userPoolId User pool identifier.
	 * @return Issuer.
	 */
	public static String getEmulatorIssuer(java.net.URI endpoint, String userPoolId) {
		String host = "localhost".equalsIgnoreCase(endpoint.getHost()) ? "127.0.0.1" : endpoint.getHost();
		return endpoint.getScheme() + "://" + host + ((endpoint.getPort() >= 0) ? ":" + endpoint.getPort() : "") + "/"
				+ userPoolId;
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
	 * A further step Cognito asks for before signing in.
	 */
	public static enum Challenge {

		/**
		 * The code from the user's authenticator app.
		 */
		MFA,

		/**
		 * A new password, on first signing in after an invitation.
		 */
		NEW_PASSWORD
	}

	/**
	 * Result of a step of signing in: either the tokens, or a further step.
	 */
	public static class LoginStep {

		private final LoginTokens tokens;

		private final String username;

		private final Challenge challenge;

		private final String challengeSession;

		private LoginStep(LoginTokens tokens, String username, Challenge challenge, String challengeSession) {
			this.tokens = tokens;
			this.username = username;
			this.challenge = challenge;
			this.challengeSession = challengeSession;
		}

		/**
		 * Indicates if an authenticator code is needed to finish signing in.
		 *
		 * @return <code>true</code> if an authenticator code is needed.
		 */
		public boolean isMfaRequired() {
			return this.challenge == Challenge.MFA;
		}

		/**
		 * Obtains the further step needed.
		 *
		 * @return {@link Challenge}, or <code>null</code> if signed in.
		 */
		public Challenge getChallenge() {
			return this.challenge;
		}

		/**
		 * Obtains the tokens, when signed in.
		 *
		 * @return {@link LoginTokens}, or <code>null</code> if a further step is
		 *         needed.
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
		 * Obtains Cognito's session for answering the further step.
		 *
		 * @return Cognito's session, or <code>null</code> if signed in.
		 */
		public String getChallengeSession() {
			return this.challengeSession;
		}

		/**
		 * Obtains Cognito's session for answering with the authenticator code.
		 *
		 * @return Cognito's session, or <code>null</code> if signed in.
		 */
		public String getMfaSession() {
			return this.challengeSession;
		}

		@Override
		public String toString() {
			return "LoginStep[" + (this.challenge == null ? "signed in" : this.challenge) + ", ****]";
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

		return toStep(username, response.authenticationResult(), response.challengeName(),
				response.challengeParameters(), response.session(), response.challengeNameAsString());
	}

	/**
	 * Creates the {@link LoginStep} from Cognito's answer.
	 */
	private static LoginStep toStep(String username, AuthenticationResultType result, ChallengeNameType challenge,
			Map<String, String> parameters, String session, String challengeName) throws LoginFailedException {

		// Signed in
		if (result != null) {
			return new LoginStep(toTokens(result), username, null, null);
		}

		// Further step needed
		String cognitoUsername = (parameters == null) ? username
				: parameters.getOrDefault("USER_ID_FOR_SRP", parameters.getOrDefault("USERNAME", username));
		if (challenge == ChallengeNameType.SOFTWARE_TOKEN_MFA) {
			return new LoginStep(null, cognitoUsername, Challenge.MFA, session);
		}
		if (challenge == ChallengeNameType.NEW_PASSWORD_REQUIRED) {
			return new LoginStep(null, cognitoUsername, Challenge.NEW_PASSWORD, session);
		}
		throw new LoginFailedException("Sign in needs a further step not yet supported: " + challengeName, null);
	}

	/**
	 * Sets the user's own password, on first signing in after an invitation.
	 *
	 * @param username         User name from the {@link LoginStep}.
	 * @param challengeSession Cognito's session from the {@link LoginStep}.
	 * @param newPassword      New password.
	 * @return {@link LoginStep}, which may still ask for an authenticator code.
	 * @throws LoginFailedException If the password is not acceptable, or the sign
	 *                              in has expired.
	 */
	public LoginStep respondToNewPassword(String username, String challengeSession, String newPassword)
			throws LoginFailedException {
		String clientSecret = this.clientSecret();
		RespondToAuthChallengeResponse response;
		try {
			response = this.service.client.respondToAuthChallenge((request) -> request
					.clientId(this.service.clientId).challengeName(ChallengeNameType.NEW_PASSWORD_REQUIRED)
					.session(challengeSession).challengeResponses(Map.of("USERNAME", username, "NEW_PASSWORD",
							newPassword, "SECRET_HASH", secretHash(username, this.service.clientId, clientSecret))));
		} catch (InvalidPasswordException ex) {
			throw new PasswordException(ex);
		} catch (NotAuthorizedException | ExpiredCodeException | CodeMismatchException ex) {
			throw new LoginFailedException(SIGN_IN_EXPIRED, ex);
		}
		return toStep(username, response.authenticationResult(), response.challengeName(),
				response.challengeParameters(), response.session(), response.challengeNameAsString());
	}

	/**
	 * <p>
	 * Signs a new user up. Cognito emails a code to confirm the email, given to
	 * {@link #confirmSignUp(String, String)}.
	 * <p>
	 * The user pool must allow users to sign themselves up.
	 *
	 * @param username User name. Not an email address, as the email is an alias.
	 * @param password Password.
	 * @param email    Email.
	 * @return Where the code was sent, masked, such as <code>j***@e***</code>.
	 * @throws LoginFailedException If unable to sign up.
	 */
	public String signUp(String username, String password, String email) throws LoginFailedException {
		String clientSecret = this.clientSecret();
		try {
			SignUpResponse response = this.service.client.signUp((request) -> request.clientId(this.service.clientId)
					.username(username).password(password)
					.userAttributes(AttributeType.builder().name("email").value(email).build())
					.secretHash(secretHash(username, this.service.clientId, clientSecret)));
			return destination(response.codeDeliveryDetails());
		} catch (UsernameExistsException | AliasExistsException ex) {
			throw new LoginFailedException("That user name is taken", ex);
		} catch (InvalidPasswordException ex) {
			throw new PasswordException(ex);
		} catch (InvalidParameterException ex) {
			throw new LoginFailedException("Check the user name and email", ex);
		} catch (NotAuthorizedException ex) {
			throw new LoginFailedException("Sign up is not available", ex);
		}
	}

	/**
	 * Confirms a sign up with the code emailed to the user.
	 *
	 * @param username User name.
	 * @param code     Code from the email.
	 * @throws LoginFailedException If the code is wrong or expired.
	 */
	public void confirmSignUp(String username, String code) throws LoginFailedException {
		String clientSecret = this.clientSecret();
		try {
			this.service.client.confirmSignUp((request) -> request.clientId(this.service.clientId).username(username)
					.confirmationCode(code).secretHash(secretHash(username, this.service.clientId, clientSecret)));
		} catch (CodeMismatchException | ExpiredCodeException | InvalidParameterException | NotAuthorizedException
				| UserNotFoundException | AliasExistsException ex) {
			throw new LoginFailedException(INCORRECT_CODE_OR_USER, ex);
		}
	}

	/**
	 * Emails a new sign up code.
	 *
	 * @param username User name.
	 */
	public void resendSignUpCode(String username) {
		String clientSecret = this.clientSecret();
		try {
			this.service.client.resendConfirmationCode((request) -> request.clientId(this.service.clientId)
					.username(username).secretHash(secretHash(username, this.service.clientId, clientSecret)));
		} catch (UserNotFoundException | InvalidParameterException | NotAuthorizedException ex) {
			// Same answer whether or not the user exists
		}
	}

	/**
	 * Emails a code to reset the password. Answers the same whether or not the
	 * user exists, so it does not reveal who has an account.
	 *
	 * @param username User name, or verified email.
	 */
	public void forgotPassword(String username) {
		String clientSecret = this.clientSecret();
		try {
			this.service.client.forgotPassword((request) -> request.clientId(this.service.clientId).username(username)
					.secretHash(secretHash(username, this.service.clientId, clientSecret)));
		} catch (UserNotFoundException | InvalidParameterException | NotAuthorizedException ex) {
			// Same answer whether or not the user exists
		}
	}

	/**
	 * Sets a new password with the code emailed by
	 * {@link #forgotPassword(String)}.
	 *
	 * @param username    User name, or verified email, as given to
	 *                    {@link #forgotPassword(String)}.
	 * @param code        Code from the email.
	 * @param newPassword New password.
	 * @throws LoginFailedException If the code is wrong or expired, or the
	 *                              password is not acceptable.
	 */
	public void confirmForgotPassword(String username, String code, String newPassword) throws LoginFailedException {
		String clientSecret = this.clientSecret();
		try {
			this.service.client.confirmForgotPassword((request) -> request.clientId(this.service.clientId)
					.username(username).confirmationCode(code).password(newPassword)
					.secretHash(secretHash(username, this.service.clientId, clientSecret)));
		} catch (InvalidPasswordException ex) {
			throw new PasswordException(ex);
		} catch (CodeMismatchException | ExpiredCodeException | InvalidParameterException | NotAuthorizedException
				| UserNotFoundException ex) {
			throw new LoginFailedException(INCORRECT_CODE_OR_USER, ex);
		}
	}

	/**
	 * Changes the signed in user's password.
	 *
	 * @param accessToken      Access token of the user.
	 * @param previousPassword Current password.
	 * @param newPassword      New password.
	 * @throws LoginFailedException If the current password is wrong, or the new
	 *                              one is not acceptable.
	 */
	public void changePassword(String accessToken, String previousPassword, String newPassword)
			throws LoginFailedException {
		try {
			this.service.client.changePassword((request) -> request.accessToken(accessToken)
					.previousPassword(previousPassword).proposedPassword(newPassword));
		} catch (InvalidPasswordException | PasswordHistoryPolicyViolationException ex) {
			throw new PasswordException(ex);
		} catch (NotAuthorizedException | InvalidParameterException ex) {
			throw new LoginFailedException("Incorrect password", ex);
		}
	}

	/**
	 * <p>
	 * Invites a user. Cognito emails a temporary password, which the user
	 * replaces on first signing in.
	 * <p>
	 * The signed in user must have the administrator role, from
	 * {@link #getAdminRole()}. Inviting only creates the user. It gives no roles:
	 * granting roles is a separate action, so inviting cannot be used to create
	 * more administrators. The email is marked verified, as receiving the
	 * temporary password proves it.
	 *
	 * @param caller   {@link HttpAccessControl} of the signed in user inviting.
	 * @param username User name. Not an email address, as the email is an alias.
	 * @param email    Email.
	 * @throws NotPermittedException If the signed in user does not have the
	 *                               administrator role.
	 * @throws LoginFailedException  If the user name or email is taken or not
	 *                               valid.
	 */
	public void invite(HttpAccessControl caller, String username, String email)
			throws NotPermittedException, LoginFailedException {
		String role = this.service.adminRole;
		if ((caller == null) || (!caller.inRole(role))) {
			throw new NotPermittedException(role);
		}
		try {
			this.service.client.adminCreateUser((request) -> request.userPoolId(this.service.userPoolId)
					.username(username).desiredDeliveryMediums(DeliveryMediumType.EMAIL)
					.userAttributes(AttributeType.builder().name("email").value(email).build(),
							AttributeType.builder().name("email_verified").value("true").build()));
		} catch (UsernameExistsException | AliasExistsException ex) {
			throw new LoginFailedException("That user name or email is taken", ex);
		} catch (InvalidParameterException ex) {
			throw new LoginFailedException("Check the user name and email", ex);
		}
	}

	/**
	 * Obtains the role, a Cognito group, needed to invite users.
	 *
	 * @return Role needed to invite users.
	 */
	public String getAdminRole() {
		return this.service.adminRole;
	}

	/**
	 * Indicates whether users may sign themselves up.
	 *
	 * @return <code>true</code> if users may sign themselves up.
	 */
	public boolean isSignUpEnabled() {
		return this.service.isSignUpEnabled;
	}

	/**
	 * Obtains where a code was sent, masked by Cognito.
	 */
	private static String destination(CodeDeliveryDetailsType details) {
		return (details == null) ? null : details.destination();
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
		String issuer = claims.getIssuer();
		if (!this.service.issuer.equals(issuer)
				&& ((this.service.localIssuer == null) || !this.service.localIssuer.equals(issuer))) {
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
