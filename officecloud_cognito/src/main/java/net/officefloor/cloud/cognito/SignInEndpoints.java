package net.officefloor.cloud.cognito;

import java.util.List;

/**
 * Where a {@link SignInPlugIn} adds its endpoints, under the base path of sign
 * in, such as <code>/api/auth</code>.
 *
 * @author Daniel Sagenschneider
 */
public interface SignInEndpoints {

	/**
	 * Obtains the base path, such as <code>/api/auth</code>, without a trailing
	 * <code>/</code>.
	 *
	 * @return Base path.
	 */
	String getBasePath();

	/**
	 * Adds an endpoint, served by a public method of a class, as a step. Its
	 * parameters are given by type, such as {@link CognitoSessions} and
	 * {@link CrossSiteCheck}.
	 *
	 * @param method   HTTP method, such as <code>POST</code>.
	 * @param path     Path under the base path, such as <code>/login</code>.
	 * @param endpoint Class serving it, the same for each of a plug in's
	 *                 endpoints.
	 * @param step     Name of its method.
	 */
	void endpoint(String method, String path, Class<?> endpoint, String step);

	/**
	 * Limits requests from one address to paths, through AWS WAF, so guessing is
	 * slowed. Only described when deploying.
	 *
	 * @param name   Name of the rule, such as <code>SignIn</code>.
	 * @param limit  Requests allowed from one address in five minutes.
	 * @param method HTTP method, such as <code>POST</code>.
	 * @param paths  Paths under the base path.
	 */
	void rateLimit(String name, int limit, String method, List<String> paths);

	/**
	 * Names where a seed user signs in with a user name and password, so a tool
	 * running the application locally can sign one in. Only described when
	 * deploying.
	 *
	 * @param path Path under the base path, such as <code>/login</code>.
	 */
	void seedSignIn(String path);

}
