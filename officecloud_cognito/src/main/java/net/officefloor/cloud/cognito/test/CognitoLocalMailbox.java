package net.officefloor.cloud.cognito.test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpHandler;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.LocalMessage;
import net.officefloor.cloud.cloudformation.LocalStandInType;
import net.officefloor.cloud.cognito.CognitoUserPoolDeployment;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserConfigType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.LambdaConfigType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolType;

/**
 * <p>
 * Stands in for email while an application signing in by password runs
 * locally, as AWS Emulator sends none. Cognito sends each code, such as to
 * reset a forgotten password, to a {@link CognitoMailbox}, which gives them as
 * {@link LocalMessage}s, so the person reads the code as they would in their
 * email. Only the code and what it is for are known, so the words are this
 * stand in's own.
 * <p>
 * Never used once deployed to AWS, where Cognito sends the email itself.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLocalMailbox implements LocalStandInType {

	/**
	 * Type of the stand in.
	 */
	public static final String TYPE = "cognito-mailbox";

	/**
	 * Setting naming the user pool.
	 */
	public static final String USER_POOL = "UserPool";

	@Override
	public String getType() {
		return TYPE;
	}

	@Override
	public Started start(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception {
		String userPoolId = context
				.getSetting(CognitoUserPoolDeployment.userPoolIdSetting((String) settings.get(USER_POOL)));
		CognitoMailbox mailbox = new CognitoMailbox(context);
		CognitoIdentityProviderClient cognito = context.configure(
				CognitoIdentityProviderClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder())).build();
		try {
			sendThrough(cognito, userPoolId, mailbox);
		} catch (Exception ex) {
			mailbox.close();
			cognito.close();
			throw ex;
		}

		return new Started() {
			@Override
			public Map<String, HttpHandler> getRoutes() {
				return Map.of();
			}

			@Override
			public Map<String, String> getEnvironment() {
				return Map.of();
			}

			@Override
			public Optional<Supplier<List<LocalMessage>>> getMessages() {
				return Optional.of(() -> mailbox.emails().stream().map(CognitoLocalMailbox::message).toList());
			}

			@Override
			public void close() {
				try {
					mailbox.close();
				} finally {
					cognito.close();
				}
			}
		};
	}

	/**
	 * Sends the user pool's email through the mailbox. Updating a user pool
	 * resets what it is not given, so all else it has is given again.
	 */
	private static void sendThrough(CognitoIdentityProviderClient cognito, String userPoolId, CognitoMailbox mailbox) {
		UserPoolType pool = cognito.describeUserPool((request) -> request.userPoolId(userPoolId)).userPool();
		software.amazon.awssdk.services.cognitoidentityprovider.model.GetUserPoolMfaConfigResponse mfa = cognito
				.getUserPoolMfaConfig((request) -> request.userPoolId(userPoolId));
		LambdaConfigType existing = pool.lambdaConfig();
		LambdaConfigType.Builder lambda = (existing == null) ? LambdaConfigType.builder() : existing.toBuilder();
		lambda.kmsKeyID(mailbox.getKeyArn()).customEmailSender(
				(sender) -> sender.lambdaArn(mailbox.getFunctionArn()).lambdaVersion("V1_0"));

		// Cognito gives back the days a temporary password lasts here too, yet
		// refuses them, as the password policy above says them
		AdminCreateUserConfigType admin = (pool.adminCreateUserConfig() == null) ? null
				: pool.adminCreateUserConfig().toBuilder().unusedAccountValidityDays(null).build();
		cognito.updateUserPool((request) -> request.userPoolId(userPoolId).policies(pool.policies())
				.deletionProtection(pool.deletionProtection()).lambdaConfig(lambda.build())
				.autoVerifiedAttributes(pool.autoVerifiedAttributes())
				.verificationMessageTemplate(pool.verificationMessageTemplate())
				.smsAuthenticationMessage(pool.smsAuthenticationMessage())
				.userAttributeUpdateSettings(pool.userAttributeUpdateSettings())
				.deviceConfiguration(pool.deviceConfiguration())
				.emailConfiguration(pool.emailConfiguration()).smsConfiguration(pool.smsConfiguration())
				.userPoolTags(ownTags(pool.userPoolTags())).adminCreateUserConfig(admin)
				.userPoolAddOns(pool.userPoolAddOns()).accountRecoverySetting(pool.accountRecoverySetting())
				.userPoolTier(pool.userPoolTier()));

		// Its MFA given back as it was set, as giving it to the update needs SMS
		if ((pool.mfaConfiguration() != null) && !"OFF".equals(pool.mfaConfigurationAsString())) {
			cognito.setUserPoolMfaConfig((request) -> request.userPoolId(userPoolId)
					.mfaConfiguration(mfa.mfaConfiguration()).softwareTokenMfaConfiguration(mfa.softwareTokenMfaConfiguration())
					.smsMfaConfiguration(mfa.smsMfaConfiguration()).emailMfaConfiguration(mfa.emailMfaConfiguration())
					.webAuthnConfiguration(mfa.webAuthnConfiguration()));
		}
		mailbox.allow(pool.arn());
	}

	/**
	 * Words an email, in plain words, from what it is for.
	 */
	static LocalMessage message(CognitoMailbox.Email email) {
		String subject;
		String purpose;
		String secret = "Code";
		switch (email.kind()) {
		case "ForgotPassword" -> {
			subject = "Reset your password";
			purpose = "To reset a forgotten password.";
		}
		case "SignUp", "ResendCode" -> {
			subject = "Confirm your email address";
			purpose = "To confirm the email address.";
		}
		case "AdminCreateUser" -> {
			subject = "Your invitation";
			purpose = "An invitation, with a temporary password.";
			secret = "Temporary password";
		}
		case "UpdateUserAttribute", "VerifyUserAttribute" -> {
			subject = "Confirm your changed email address";
			purpose = "To confirm a changed email address.";
		}
		case "Authentication" -> {
			subject = "Sign in";
			purpose = "To sign in.";
		}
		default -> {
			subject = "Your code";
			purpose = "From the application.";
		}
		}
		return new LocalMessage("cognito-" + email.id(), LocalMessage.EMAIL, email.address(), null, subject,
				email.sent(), purpose + "\n\nUser name: " + email.username() + "\n" + secret + ": " + email.code(), null);
	}

	/**
	 * Obtains the user pool's own tags, without those AWS gives, such as
	 * CloudFormation's, which Cognito refuses to be given.
	 */
	private static Map<String, String> ownTags(Map<String, String> tags) {
		Map<String, String> own = new java.util.HashMap<>();
		tags.forEach((name, value) -> {
			if (!name.startsWith("aws:")) {
				own.put(name, value);
			}
		});
		return own;
	}

}
