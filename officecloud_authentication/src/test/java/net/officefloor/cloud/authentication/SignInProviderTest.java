package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.officefloor.cloud.authentication.provider.AppleSignIn;
import net.officefloor.cloud.authentication.provider.GoogleSignIn;
import net.officefloor.cloud.authentication.provider.LinkedInSignIn;
import net.officefloor.cloud.authentication.provider.OpenIdConnectSignIn;
import net.officefloor.cloud.authentication.provider.SignInProvider;
import net.officefloor.cloud.secrets.Secret;
import net.officefloor.cloud.secrets.Secrets;
import software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderTypeType;

/**
 * Tests the {@link SignInProvider} instances.
 *
 * @author Daniel Sagenschneider
 */
public class SignInProviderTest {

	/**
	 * Custom provider, named by class in configuration.
	 */
	public static class OktaSignIn extends OpenIdConnectSignIn {
		public OktaSignIn() {
			super("okta", "Okta", "https://example.okta.com", "openid email");
		}
	}

	private static final Secrets SECRETS = (name) -> new Secret(name, "value-of-" + name);

	@Test
	public void readyMadeByIdentifier() {
		List<SignInProvider> providers = SignInProvider.parse(" google, Facebook ,apple,amazon,linkedin ");
		assertEquals(List.of("google", "facebook", "apple", "amazon", "linkedin"),
				providers.stream().map(SignInProvider::getId).toList());
		assertEquals(List.of("Google", "Facebook", "SignInWithApple", "LoginWithAmazon", "LinkedIn"),
				providers.stream().map(SignInProvider::getName).toList());
	}

	@Test
	public void customByClassName() {
		SignInProvider provider = SignInProvider.parse(OktaSignIn.class.getName()).get(0);
		assertEquals("okta", provider.getId());
		assertEquals(IdentityProviderTypeType.OIDC, provider.getProviderType());
	}

	@Test
	public void noProviders() {
		assertTrue(SignInProvider.parse(null).isEmpty());
		assertTrue(SignInProvider.parse(" ").isEmpty());
	}

	@Test
	public void badProviders() {
		assertThrows(IllegalArgumentException.class, () -> SignInProvider.parse("github"));
		assertThrows(IllegalArgumentException.class, () -> SignInProvider.parse(String.class.getName()));
		assertThrows(IllegalArgumentException.class, () -> SignInProvider.parse("google,google"));
		assertThrows(IllegalArgumentException.class,
				() -> new OpenIdConnectSignIn("x", "X", "http://insecure.example", "openid"));
		assertThrows(IllegalArgumentException.class,
				() -> new OpenIdConnectSignIn("x", "X", "https://example.com", "email"), "Needs openid");
		assertThrows(IllegalArgumentException.class,
				() -> new OpenIdConnectSignIn("Bad_Id", "X", "https://example.com", "openid"));
	}

	@Test
	public void chargedOnlyBeyondFreeProviders() {
		assertFalse(new GoogleSignIn().isChargedPerUser());
		assertFalse(new AppleSignIn().isChargedPerUser());
		assertTrue(new LinkedInSignIn().isChargedPerUser());
		assertTrue(new OktaSignIn().isChargedPerUser());
	}

	@Test
	public void googleDetails() {
		assertEquals(Map.of("authorize_scopes", "openid email profile", "client_id",
				"value-of-cognito.provider.google.client_id", "client_secret",
				"value-of-cognito.provider.google.client_secret"), new GoogleSignIn().getProviderDetails(SECRETS));
	}

	@Test
	public void appleDetails() {
		Map<String, String> details = new AppleSignIn().getProviderDetails(SECRETS);
		assertEquals("value-of-cognito.provider.apple.private_key", details.get(AppleSignIn.PRIVATE_KEY));
		assertEquals("value-of-cognito.provider.apple.team_id", details.get(AppleSignIn.TEAM_ID));
		assertEquals("value-of-cognito.provider.apple.key_id", details.get(AppleSignIn.KEY_ID));
		assertFalse(details.containsKey(SignInProvider.CLIENT_SECRET), "Apple uses a private key");
	}

	@Test
	public void openIdConnectDetails() {
		Map<String, String> details = new LinkedInSignIn().getProviderDetails(SECRETS);
		assertEquals("https://www.linkedin.com/oauth", details.get(OpenIdConnectSignIn.OIDC_ISSUER));
		assertEquals("GET", details.get(OpenIdConnectSignIn.ATTRIBUTES_REQUEST_METHOD));
		assertEquals("openid profile email", details.get(SignInProvider.AUTHORIZE_SCOPES));
	}

	@Test
	public void toStringHidesSecrets() {
		assertEquals("SignInProvider[google]", new GoogleSignIn().toString());
	}

	@Test
	public void safeReturnPath() {
		assertEquals("/dashboard?tab=2", CognitoSessions.safeReturnPath("/dashboard?tab=2"));
		for (String unsafe : new String[] { null, "", "dashboard", "https://evil.example", "//evil.example",
				"/\\evil.example", "/a\r\nb", "/a b" }) {
			assertEquals("/", CognitoSessions.safeReturnPath(unsafe), String.valueOf(unsafe));
		}
	}

	@Test
	public void codeChallenge() {
		// RFC 7636 appendix B
		assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
				CognitoSessions.codeChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));
	}

}
