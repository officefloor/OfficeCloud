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
		this.endpoints("https://www.linkedin.com/oauth/v2/authorization", "https://www.linkedin.com/oauth/v2/accessToken",
				"https://api.linkedin.com/v2/userinfo", "https://www.linkedin.com/oauth/openid/jwks");
	}

}
