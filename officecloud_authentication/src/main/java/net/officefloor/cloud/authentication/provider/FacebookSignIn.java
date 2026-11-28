package net.officefloor.cloud.authentication.provider;

import software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderTypeType;

/**
 * Sign in with Facebook. Its users count in Cognito's free allowance.
 *
 * @author Daniel Sagenschneider
 */
public class FacebookSignIn extends SignInProvider {

	/**
	 * Identifier.
	 */
	public static final String ID = "facebook";

	/**
	 * Instantiate.
	 */
	public FacebookSignIn() {
		super(ID, "Facebook", IdentityProviderTypeType.FACEBOOK, "public_profile,email");
	}

}
