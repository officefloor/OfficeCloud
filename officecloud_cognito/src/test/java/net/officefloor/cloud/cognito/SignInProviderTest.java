package net.officefloor.cloud.cognito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.cloud.cognito.provider.OpenIdConnectSignIn;
import net.officefloor.cloud.cognito.provider.SignInProvider;
import net.officefloor.cloud.secrets.Secret;
import net.officefloor.cloud.secrets.Secrets;
import software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderTypeType;

/**
 * Tests the {@link SignInProvider} instances, found as {@link SignInPlugIn}
 * instances on the class path.
 *
 * @author Daniel Sagenschneider
 */
public class SignInProviderTest {

	/**
	 * Custom provider, extending the one for any OpenID Connect provider.
	 */
	public static class OktaSignIn extends OpenIdConnectSignIn {
		public OktaSignIn() {
			super("okta", "Okta", "https://example.okta.com", "openid email");
		}
	}

	private static final Secrets SECRETS = (name) -> new Secret(name, "value-of-" + name);

	/**
	 * Provider of a type Cognito has built in, as a social provider's plug in
	 * is.
	 */
	public static class SocialSignIn extends SignInProvider {
		public SocialSignIn() {
			super("social", "Social", IdentityProviderTypeType.FACEBOOK, "public_profile,email");
		}
	}

	/**
	 * Second plug in with the identifier of {@link SocialSignIn}.
	 */
	public static class OtherSocialSignIn extends SocialSignIn {
	}

	/**
	 * Makes a {@link ClassLoader} with the plug ins on its class path, as each
	 * plug in's jar lists itself.
	 *
	 * @param folder  Folder for the services file.
	 * @param plugIns {@link SignInPlugIn} classes.
	 * @return {@link URLClassLoader}.
	 */
	private static URLClassLoader classPath(Path folder, Class<?>... plugIns) throws Exception {
		Path services = folder.resolve("META-INF/services/" + SignInPlugIn.class.getName());
		Files.createDirectories(services.getParent());
		StringBuilder list = new StringBuilder();
		for (Class<?> plugIn : plugIns) {
			list.append(plugIn.getName()).append('\n');
		}
		Files.writeString(services, list.toString());
		return new URLClassLoader(new URL[] { folder.toUri().toURL() }, SignInProviderTest.class.getClassLoader());
	}

	@Test
	public void foundOnClassPath(@TempDir Path folder) throws Exception {
		try (URLClassLoader classLoader = classPath(folder, TestProviderSignIn.class, OktaSignIn.class,
				SocialSignIn.class)) {
			List<SignInPlugIn> plugIns = SignInPlugIns.load(classLoader);
			assertEquals(List.of("okta", "social", "test"), plugIns.stream().map(SignInPlugIn::getId).toList(),
					"All found, in order");
			assertEquals(List.of("Okta", "Social", "TestProvider"),
					SignInPlugIns.providers(plugIns).stream().map(SignInProvider::getName).toList());
			assertEquals(IdentityProviderTypeType.OIDC, SignInPlugIns.providers(plugIns).get(0).getProviderType());
		}
	}

	@Test
	public void noneInBase() {
		assertEquals(List.of(), SignInPlugIns.load(SignInProviderTest.class.getClassLoader()),
				"The base offers no way of signing in by itself, each being a plug in");
	}

	@Test
	public void overriddenForTests(@TempDir Path folder) throws Exception {
		try (URLClassLoader classLoader = classPath(folder, SocialSignIn.class)) {
			SignInPlugIns.setOverride(List.of(new OktaSignIn()));
			try {
				assertEquals(List.of("okta"),
						SignInPlugIns.load(classLoader).stream().map(SignInPlugIn::getId).toList());
			} finally {
				SignInPlugIns.setOverride(null);
			}
			assertEquals(List.of("social"),
					SignInPlugIns.load(classLoader).stream().map(SignInPlugIn::getId).toList(), "Class path once cleared");
		}
	}

	@Test
	public void byClassName() {
		assertEquals("okta", SignInProvider.of(OktaSignIn.class.getName()).getId());
	}

	@Test
	public void sameIdentifierTwice(@TempDir Path folder) throws Exception {
		try (URLClassLoader classLoader = classPath(folder, SocialSignIn.class, OtherSocialSignIn.class)) {
			IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
					() -> SignInPlugIns.load(classLoader));
			assertTrue(ex.getMessage().contains("'social'"), ex.getMessage());
		}
	}

	@Test
	public void badProviders() {
		assertThrows(IllegalArgumentException.class, () -> SignInProvider.of("github"));
		assertThrows(IllegalArgumentException.class, () -> SignInProvider.of(String.class.getName()));
		assertThrows(IllegalArgumentException.class,
				() -> new OpenIdConnectSignIn("x", "X", "http://insecure.example", "openid"));
		assertThrows(IllegalArgumentException.class,
				() -> new OpenIdConnectSignIn("x", "X", "https://example.com", "email"), "Needs openid");
		assertThrows(IllegalArgumentException.class,
				() -> new OpenIdConnectSignIn("Bad_Id", "X", "https://example.com", "openid"));
	}

	@Test
	public void chargedOnlyBeyondFreeProviders() {
		assertFalse(new SocialSignIn().isChargedPerUser(), "In the free allowance");
		assertTrue(new OktaSignIn().isChargedPerUser(), "OpenID Connect has only 50 free a month");
	}

	@Test
	public void details() {
		assertEquals(Map.of("authorize_scopes", "public_profile,email", "client_id",
				"value-of-cognito.provider.social.client_id", "client_secret",
				"value-of-cognito.provider.social.client_secret"), new SocialSignIn().getProviderDetails(SECRETS));
	}

	@Test
	public void openIdConnectDetails() {
		Map<String, String> details = new OktaSignIn().getProviderDetails(SECRETS);
		assertEquals("https://example.okta.com", details.get(OpenIdConnectSignIn.OIDC_ISSUER));
		assertEquals("GET", details.get(OpenIdConnectSignIn.ATTRIBUTES_REQUEST_METHOD));
		assertEquals("openid email", details.get(SignInProvider.AUTHORIZE_SCOPES));
	}

	@Test
	public void labelDefaultsToName() {
		assertEquals("Okta", new OktaSignIn().getLabel());
		assertEquals("Test Provider", new TestProviderSignIn().getLabel());
	}

	@Test
	public void toStringHidesSecrets() {
		assertEquals("SignInProvider[social]", new SocialSignIn().toString());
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
