package net.officefloor.cloud.authentication.provider;

import software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderTypeType;

/**
 * Sign in with an Amazon account (Login with Amazon). Its users count in
 * Cognito's free allowance.
 *
 * @author Daniel Sagenschneider
 */
public class AmazonSignIn extends SignInProvider {

	/**
	 * Identifier.
	 */
	public static final String ID = "amazon";

	/**
	 * Instantiate.
	 */
	public AmazonSignIn() {
		super(ID, "LoginWithAmazon", IdentityProviderTypeType.LOGIN_WITH_AMAZON, "profile");
	}

}
