package net.officefloor.cloud.cognito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import net.officefloor.cloud.ses.test.EmailExtension;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.cognito.test.CognitoExtension;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AliasAttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.EmailSendingAccountType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExplicitAuthFlowsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.PreventUserExistenceErrorTypes;
import software.amazon.awssdk.services.cognitoidentityprovider.model.TimeUnitsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolClientType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolTierType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.VerifiedAttributeType;

/**
 * Tests the {@link CognitoUserPoolSettings} against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoUserPoolSettingsTest {

	private static final String USER = "settings-user";

	private static final String PASSWORD_USER = "password-user";

	private static final String PASSWORD = "Local-Passw0rd!";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).user(USER, PASSWORD)
			.user(PASSWORD_USER, PASSWORD);

	/**
	 * Verified SES identity, as Cognito sends through only one verified, as on
	 * AWS.
	 */
	@RegisterExtension
	@Order(4)
	static final EmailExtension email = new EmailExtension(emulator, "settings.example.com");

	private static UserPoolType userPool() {
		return cognito.getClient().describeUserPool((request) -> request.userPoolId(cognito.getUserPoolId()))
				.userPool();
	}

	private static UserPoolClientType appClient() {
		return cognito.getClient().describeUserPoolClient(
				(request) -> request.userPoolId(cognito.getUserPoolId()).clientId(cognito.getClientId()))
				.userPoolClient();
	}

	@UsesAwsEmulatorTest
	public void userPool_settings() {
		UserPoolType pool = userPool();
		assertEquals(UserPoolTierType.ESSENTIALS, pool.userPoolTier(), "Never Plus");
		assertTrue(pool.adminCreateUserConfig().allowAdminCreateUserOnly(), "Only the application makes users");
		assertEquals(List.of(AliasAttributeType.EMAIL), pool.aliasAttributes(), "Sign in by verified email too");
		assertEquals(List.of(VerifiedAttributeType.EMAIL), pool.autoVerifiedAttributes());
		assertEquals(EmailSendingAccountType.COGNITO_DEFAULT, pool.emailConfiguration().emailSendingAccount(),
				"Cognito sends email itself, free");
		assertFalse(pool.usernameConfiguration().caseSensitive(), "User names ignore case");

		// Only its length, so seed users are taken with or without sign in by password
		assertEquals(CognitoUserPoolSettings.MINIMUM_PASSWORD_LENGTH, pool.policies().passwordPolicy().minimumLength());
		assertFalse(pool.policies().passwordPolicy().requireUppercase(), "Not the kinds of characters");
		assertFalse(pool.policies().passwordPolicy().requireLowercase());
		assertFalse(pool.policies().passwordPolicy().requireNumbers());
		assertFalse(pool.policies().passwordPolicy().requireSymbols());
	}

	@UsesAwsEmulatorTest
	public void emailThroughSes() {
		String identityArn = "arn:aws:ses:us-east-1:000000000000:identity/" + email.getDomain();

		// Cognito may send from the identity only with its sending policy, as on AWS
		email.getSesClient().createEmailIdentityPolicy((request) -> request.emailIdentity(email.getDomain())
				.policyName("cognito").policy(CognitoUserPoolSettings.sesSendingPolicy(identityArn)));
		String poolId = cognito.getClient()
				.createUserPool((request) -> CognitoUserPoolSettings.emailThroughSes(
						CognitoUserPoolSettings.userPool(request.poolName("ses-pool")), identityArn,
						"Example <no-reply@" + email.getDomain() + ">"))
				.userPool().id();
		try {
			UserPoolType pool = cognito.getClient().describeUserPool((request) -> request.userPoolId(poolId))
					.userPool();
			assertEquals(EmailSendingAccountType.DEVELOPER, pool.emailConfiguration().emailSendingAccount());
			assertEquals(identityArn, pool.emailConfiguration().sourceArn());
			assertEquals("Example <no-reply@" + email.getDomain() + ">", pool.emailConfiguration().from());
		} finally {
			cognito.getClient().deleteUserPool((request) -> request.userPoolId(poolId));
		}
	}

	@UsesAwsEmulatorTest
	public void appClient_settings() {
		UserPoolClientType client = appClient();
		assertNotNull(client.clientSecret(), "Confidential client");
		assertEquals(Set.of(ExplicitAuthFlowsType.ALLOW_REFRESH_TOKEN_AUTH, ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH),
				Set.copyOf(client.explicitAuthFlows()),
				"The base only refreshes, each plug in adding its own way, here the stand in's for the test users");
		assertEquals(PreventUserExistenceErrorTypes.ENABLED, client.preventUserExistenceErrors());
		assertTrue(client.enableTokenRevocation());
		assertEquals(60, client.accessTokenValidity());
		assertEquals(60, client.idTokenValidity());
		assertEquals(30, client.refreshTokenValidity());
		assertEquals(TimeUnitsType.MINUTES, client.tokenValidityUnits().accessToken());
		assertEquals(TimeUnitsType.MINUTES, client.tokenValidityUnits().idToken());
		assertEquals(TimeUnitsType.DAYS, client.tokenValidityUnits().refreshToken());
		assertEquals(CognitoUserPoolSettings.AUTH_SESSION_MINUTES, client.authSessionValidity());
	}


}
