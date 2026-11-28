package net.officefloor.cloud.authentication.captcha;

/**
 * <p>
 * Checks that a person, not a script, is making a request, such as signing
 * themselves up.
 * <p>
 * The browser obtains a challenge, solves it, and sends the solution with its
 * request. The server checks the solution before doing anything else. Each
 * solution is accepted once only.
 *
 * @author Daniel Sagenschneider
 */
public interface Captcha {

	/**
	 * Creates a challenge for the browser to solve.
	 *
	 * @return Challenge, as JSON for the browser.
	 */
	String createChallenge();

	/**
	 * Checks the solution the browser sent. A solution is accepted once only.
	 *
	 * @param solution Solution from the browser. May be <code>null</code>.
	 * @return <code>true</code> if solved, and not used before.
	 */
	boolean verify(String solution);

}
