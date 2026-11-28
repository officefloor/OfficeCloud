package net.officefloor.cloud.authentication.provider;

import software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderTypeType;

/**
 * Sign in with Google. Its users count in Cognito's free allowance.
 *
 * @author Daniel Sagenschneider
 */
public class GoogleSignIn extends SignInProvider {

	/**
	 * Identifier.
	 */
	public static final String ID = "google";

	/**
	 * Instantiate.
	 */
	public GoogleSignIn() {
		super(ID, "Google", IdentityProviderTypeType.GOOGLE, "openid email profile");
	}

}
