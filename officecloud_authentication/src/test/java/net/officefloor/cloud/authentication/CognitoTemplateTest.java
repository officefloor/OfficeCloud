package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.officefloor.activity.compose.build.ComposeArchitect;
import net.officefloor.activity.compose.build.ComposeEmployer;
import net.officefloor.cloud.authentication.captcha.AltchaCaptcha;
import net.officefloor.cloud.authentication.provider.AppleSignIn;
import net.officefloor.cloud.authentication.provider.GoogleSignIn;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate.SecretSource;
import net.officefloor.cloud.cloudformation.WebAcl;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.web.compile.WebCompileOfficeFloor;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitectEmployer;

/**
 * Tests compiling a sign in application, with no AWS, describes all of its
 * infrastructure.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoTemplateTest {

	/**
	 * Compiles a sign in application with providers, describing it.
	 */
	private static CloudFormationTemplate describe(String callbackUrl) throws Exception {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null); // only collect, no AWS
		AwsDeployment.setCurrent(collect);
		try {
			WebCompileOfficeFloor compiler = new WebCompileOfficeFloor();
			compiler.mockHttpServer((server) -> {
			});
			compiler.web((context) -> {
				OfficeArchitect office = context.getOfficeArchitect();
				office.addOfficeManagedObjectSource("SECRETS", SecretsManagedObjectSource.class.getName())
						.addOfficeManagedObject("SECRETS", ManagedObjectScope.THREAD);
				ComposeArchitect compose = ComposeEmployer.employComposeArchitect(office,
						context.getOfficeSourceContext());
				HttpSecurityArchitect security = HttpSecurityArchitectEmployer.employHttpSecurityArchitect(
						context.getWebArchitect(), compose, office, context.getOfficeSourceContext());
				CognitoHttpSecurity.addCognitoSecurity("COGNITO", "app_sessions", "https://app.example.com", security,
						office, (login) -> {
							login.addProperty(CognitoLoginManagedObjectSource.PROPERTY_DOMAIN, "example-app");
							login.addProperty(CognitoLoginManagedObjectSource.PROPERTY_PROVIDERS, "google,apple");
							login.addProperty(CognitoLoginManagedObjectSource.PROPERTY_CALLBACK_URL,
									callbackUrl);
						});
				CognitoHttpSecurity.addLoginEndpoints("/auth", context.getWebArchitect(), office);
				security.informWebArchitect();
			});
			compiler.compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}
		return collect.getTemplate();
	}

	@Test
	public void callbackOnApplicationAddress() throws Exception {
		CloudFormationTemplate template = describe("/auth/callback");
		assertEquals(List.of(FrontDoor.origin("/auth/callback")),
				template.getResources().get("UserPoolClientOfficecloud").getProperties().get("CallbackURLs"),
				"On the address the deployer gives, never from the distribution");
		assertEquals(Map.of("Fn::Sub", "${" + FrontDoor.ORIGIN_PARAMETER + "}/auth/callback"),
				FrontDoor.origin("/auth/callback"));
	}

	@Test
	public void describesSignInWhileCompiling() throws Exception {
		CloudFormationTemplate template = describe("https://app.example.com/auth/callback");

		// The sessions table
		assertTrue(template.getResources().containsKey("TableAppSessions"), "Sessions table");

		// Where the sessions are, so a local run can record who made each request
		net.officefloor.cloud.cloudformation.SessionLookup lookup = template.getSessionLookups()
				.get(CognitoSessionLookupType.TYPE + "-app_sessions");
		assertEquals(CognitoSessionLookupType.TYPE, lookup.getType());
		assertEquals("app_sessions", lookup.getSettings().get(CognitoSessionLookupType.TABLE));
		assertEquals(SessionCipher.DEFAULT_KEY_SECRET, lookup.getSettings().get(CognitoSessionLookupType.KEY_SECRET));
		assertEquals(CognitoSessions.DEFAULT_IDLE_TIMEOUT.toDays(),
				((Number) lookup.getSettings().get(CognitoSessionLookupType.IDLE_TIMEOUT_DAYS)).longValue());

		// Where a seed user signs in, so a local run can sign one in by name
		net.officefloor.cloud.cloudformation.SignIn signIn = template.getSignIns().get("cognito-login-auth");
		assertEquals("/auth/login", signIn.getPath());

		// User pool, from the same settings as the SDK uses
		Map<String, CloudFormationTemplate.Resource> resources = template.getResources();
		CloudFormationTemplate.Resource pool = resources.get("UserPoolOfficecloud");
		assertEquals("AWS::Cognito::UserPool", pool.getType());
		assertEquals("ESSENTIALS", pool.getProperties().get("UserPoolTier"));
		assertEquals("officecloud", pool.getProperties().get("UserPoolName"));
		assertEquals(List.of("email"), pool.getProperties().get("AliasAttributes"));
		assertEquals(Map.of("AllowAdminCreateUserOnly", true), pool.getProperties().get("AdminCreateUserConfig"));
		CloudFormationTemplate.Resource client = resources.get("UserPoolClientOfficecloud");
		assertEquals(CloudFormationTemplate.ref("UserPoolOfficecloud"), client.getProperties().get("UserPoolId"));
		assertEquals(true, client.getProperties().get("GenerateSecret"));
		assertEquals("ENABLED", client.getProperties().get("PreventUserExistenceErrors"));
		assertEquals(List.of("https://app.example.com/auth/callback"), client.getProperties().get("CallbackURLs"));
		assertEquals("example-app", resources.get("UserPoolDomainOfficecloud").getProperties().get("Domain"));
		assertEquals("admin", resources.get("UserPoolGroupUserPoolOfficecloudAdmin").getProperties().get("GroupName"));
		CloudFormationTemplate.Resource googleProvider = resources.get("UserPoolProviderUserPoolOfficecloudGoogle");
		@SuppressWarnings("unchecked")
		Map<String, Object> googleDetails = (Map<String, Object>) googleProvider.getProperties().get("ProviderDetails");
		assertEquals(CognitoUserPoolDeployment.SET_AFTER_DEPLOYMENT, googleDetails.get("client_secret"),
				"Never a secret in the template");
		assertTrue(template.toJson().contains("\"DependsOn\":[\"UserPoolProviderUserPoolOfficecloudGoogle\""),
				"Client after its providers");

		// Ids the running application reads
		assertEquals(Set.of(CognitoUserPoolDeployment.userPoolIdSetting("officecloud"),
				CognitoUserPoolDeployment.clientIdSetting("officecloud"),
				net.officefloor.cloud.dynamodb.DynamoDbKeyValueStore.tableSetting("app_sessions")),
				template.getSettings().keySet());
		assertEquals(Set.of(CognitoUserPoolDeployment.AfterUserPool.TYPE, CognitoUsersDeployment.TYPE),
				Set.copyOf(template.getAfterDeployments().values().stream().map((work) -> work.getType()).toList()),
				"MFA, client secret and provider details after, then the users");
		assertEquals(Map.of(CognitoUsersDeployment.USER_POOL, "officecloud", CognitoUsersDeployment.ADMIN_ROLE, "admin",
				CognitoUsersDeployment.MINIMUM_PASSWORD_LENGTH, CognitoUserPoolSettings.MINIMUM_PASSWORD_LENGTH),
				template.getAfterDeployments().get(CognitoUsersDeployment.TYPE + ":officecloud").getSettings(),
				"Never a user name or password");

		// Least access: the table, the secrets path, and inviting users
		assertEquals(Set.of(CloudFormationTemplate.getAtt("TableAppSessions", "Arn"),
				CloudFormationTemplate.sub(SecretsManagedObjectSource.parameterArn(SecretsManagedObjectSource.DEFAULT_PATH)),
				CloudFormationTemplate.getAtt("UserPoolOfficecloud", "Arn")),
				Set.copyOf(template.getStatements().stream().map(CloudFormationTemplate.Statement::getResource).toList()));

		// Secrets: keys made on first deployment, provider details provided
		Map<String, SecretSource> secrets = new java.util.HashMap<>();
		for (CloudFormationTemplate.SecretRequirement secret : template.getSecrets()) {
			secrets.put(secret.getName(), secret.getSource());
		}
		assertEquals(SecretSource.GENERATED_KEY, secrets.get(SessionCipher.DEFAULT_KEY_SECRET));
		assertEquals(SecretSource.GENERATED_KEY, secrets.get(AltchaCaptcha.DEFAULT_KEY_SECRET));
		GoogleSignIn google = new GoogleSignIn();
		AppleSignIn apple = new AppleSignIn();
		for (String detail : google.getSecretDetails()) {
			assertEquals(SecretSource.PROVIDED, secrets.get(google.getSecretName(detail)), detail);
		}
		for (String detail : List.of(AppleSignIn.TEAM_ID, AppleSignIn.KEY_ID, AppleSignIn.PRIVATE_KEY)) {
			assertEquals(SecretSource.PROVIDED, secrets.get(apple.getSecretName(detail)), detail);
		}
		assertEquals(SecretsManagedObjectSource.DEFAULT_PATH, template.getSecretsPath());

		// WAF rate rules on the sign in endpoints, under the same base path
		WebAcl webAcl = WebAcl.of(template);
		assertEquals(3, webAcl.getRuleCount(), "Leaves 2 of the Free plan's 5 rules");
		String rules = webAcl.getRules().toString();
		assertTrue(rules.contains("Name=SignIn"), rules);
		assertTrue(rules.contains("Limit=" + CognitoHttpSecurity.SIGN_IN_RATE_LIMIT), rules);
		for (String path : new String[] { "/auth/login", "/auth/login/mfa", "/auth/login/password", "/auth/signup",
				"/auth/signup/resend", "/auth/password/forgot", "/auth/signup/confirm", "/auth/password/reset" }) {
			assertTrue(rules.contains("SearchString=" + path + ","), path);
		}
		assertTrue(!rules.contains("/auth/logout"), "Only guessing and email sending are limited");
		assertEquals(SecretSource.AFTER_DEPLOYMENT, secrets.get(CognitoLoginManagedObjectSource.DEFAULT_CLIENT_SECRET),
				"Copied from the app client");
	}

}
