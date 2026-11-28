package net.officefloor.cloud.authentication.provider;

/**
 * Sign in with LinkedIn, through OpenID Connect. Cognito charges for its users
 * beyond 50 monthly active users.
 *
 * @author Daniel Sagenschneider
 */
public class LinkedInSignIn extends OpenIdConnectSignIn {

	/**
	 * Identifier.
	 */
	public static final String ID = "linkedin";

	/**
	 * Instantiate.
	 */
	public LinkedInSignIn() {
		super(ID, "LinkedIn", "https://www.linkedin.com/oauth", "openid profile email");
	}

}
