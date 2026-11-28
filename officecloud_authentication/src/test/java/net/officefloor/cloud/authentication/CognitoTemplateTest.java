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
import net.officefloor.cloud.cloudformation.CloudFormationTemplate.SecretSource;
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

	@Test
	public void describesSignInWhileCompiling() throws Exception {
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
							login.addProperty(CognitoLoginManagedObjectSource.PROPERTY_USER_POOL_ID, "us-east-1_test");
							login.addProperty(CognitoLoginManagedObjectSource.PROPERTY_CLIENT_ID, "client");
							login.addProperty(CognitoLoginManagedObjectSource.PROPERTY_PROVIDERS, "google,apple");
							login.addProperty(CognitoLoginManagedObjectSource.PROPERTY_DOMAIN_URL,
									"https://example.auth.us-east-1.amazoncognito.com");
							login.addProperty(CognitoLoginManagedObjectSource.PROPERTY_CALLBACK_URL,
									"https://app.example.com/auth/callback");
						});
				CognitoHttpSecurity.addLoginEndpoints("/auth", context.getWebArchitect(), office);
				security.informWebArchitect();
			});
			compiler.compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}
		CloudFormationTemplate template = collect.getTemplate();

		// The sessions table
		assertTrue(template.getResources().containsKey("TableAppSessions"), "Sessions table");

		// Least access: the table and the secrets path only
		assertEquals(Set.of(CloudFormationTemplate.getAtt("TableAppSessions", "Arn"),
				CloudFormationTemplate.sub(SecretsManagedObjectSource.parameterArn(SecretsManagedObjectSource.DEFAULT_PATH))),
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
	}

}
