package net.officefloor.cloud.cognito;

import net.officefloor.cloud.cognito.provider.OpenIdConnectSignIn;

/**
 * A provider of the base's own tests, so they sign in through the code flow
 * naming no real provider, as each is a plug in of its own.
 *
 * @author Daniel Sagenschneider
 */
public class TestProviderSignIn extends OpenIdConnectSignIn {

	/**
	 * Identifier.
	 */
	public static final String ID = "test";

	/**
	 * Instantiate.
	 */
	public TestProviderSignIn() {
		super(ID, "TestProvider", "https://provider.example.com", "openid email");
		// Its own endpoints, so no address of it is looked up
		this.endpoints("https://provider.example.com/authorize", "https://provider.example.com/token", "https://provider.example.com/userinfo",
				"https://provider.example.com/jwks");
	}

	@Override
	public String getLabel() {
		return "Test Provider";
	}

}
