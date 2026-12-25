package net.officefloor.cloud.cognito.test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpHandler;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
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
 * reset a forgotten password, to a {@link CognitoMailbox}, and a page on the
 * application's own origin shows them, newest first, so the person reads the
 * code as they would in their email.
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
	 * Path the emails are shown at, on the application's own origin.
	 */
	public static final String PATH = "/.local/mail/";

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

		HttpHandler handler = (exchange) -> {
			if (!PATH.equals(exchange.getRequestURI().getPath()) || !"GET".equals(exchange.getRequestMethod())) {
				LocalSignInPage.send(exchange, 404, "text/plain", "Not found");
				return;
			}
			List<CognitoMailbox.Email> emails = new ArrayList<>(mailbox.emails());
			Collections.reverse(emails);
			LocalSignInPage.send(exchange, 200, "text/html; charset=utf-8", page(emails));
		};
		return new Started() {
			@Override
			public Map<String, HttpHandler> getRoutes() {
				return Map.of(PATH, handler);
			}

			@Override
			public Map<String, String> getEnvironment() {
				return Map.of();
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
	 * Writes the page of the emails.
	 */
	static String page(List<CognitoMailbox.Email> emails) {
		StringBuilder html = new StringBuilder();
		html.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
				.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
				.append("<title>Local email</title></head><body>");
		html.append("<h1>Email</h1>");
		html.append("<p>This page stands in for email while the application is tried on this computer. ")
				.append("Once released, people get these in their own email.</p>");
		if (emails.isEmpty()) {
			html.append("<p>No email has been sent yet.</p>");
		}
		for (CognitoMailbox.Email email : emails) {
			html.append("<article><h2>To ").append(LocalSignInPage.escape(email.username())).append("</h2><p>")
					.append(LocalSignInPage.escape(describe(email.kind()))).append("</p><p>Code: <code>")
					.append(LocalSignInPage.escape(email.code())).append("</code></p></article>");
		}
		html.append("</body></html>");
		return html.toString();
	}

	/**
	 * Says what an email is for, in plain words.
	 */
	private static String describe(String kind) {
		return switch (kind) {
		case "ForgotPassword" -> "To reset a forgotten password.";
		case "SignUp", "ResendCode" -> "To confirm the email address.";
		case "AdminCreateUser" -> "An invitation, with a temporary password.";
		case "UpdateUserAttribute", "VerifyUserAttribute" -> "To confirm a changed email address.";
		case "Authentication" -> "To sign in.";
		default -> "From the application.";
		};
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
