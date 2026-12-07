package net.officefloor.cloud.cloudformation;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * <p>
 * Looks up who a request's session belongs to, when the application runs
 * locally, for the {@link SessionLookup}s of its type.
 * <p>
 * Provided by the module owning the sessions, such as sign in, through
 * {@link java.util.ServiceLoader}, so the format of a session stays with it. A
 * tool running the application locally uses it to record who made each
 * request. It only reads, so looking never changes what the application sees.
 *
 * @author Daniel Sagenschneider
 */
public interface SessionLookupType {

	/**
	 * User a session belongs to.
	 *
	 * @param user   Name of the user.
	 * @param groups Groups of the user, being their roles.
	 */
	record SignedIn(String user, List<String> groups) {
	}

	/**
	 * Sessions of the application, opened to look in, and closed once done.
	 */
	@FunctionalInterface
	interface Sessions extends AutoCloseable {

		/**
		 * Looks up who a request is signed in as, from its cookies.
		 *
		 * @param cookies Cookies of the request, by name.
		 * @return {@link SignedIn}, or empty when not signed in.
		 * @throws Exception If fails to look.
		 */
		Optional<SignedIn> signedIn(Map<String, String> cookies) throws Exception;

		@Override
		default void close() throws Exception {
			// Nothing to close
		}
	}

	/**
	 * Obtains the type of sessions this looks in, such as
	 * <code>cognito-sessions</code>.
	 *
	 * @return Type.
	 */
	String getType();

	/**
	 * Opens the sessions to look in.
	 *
	 * @param settings Settings of the {@link SessionLookup}, as described.
	 * @param context  {@link AfterDeploymentContext} of what was deployed.
	 * @return {@link Sessions}.
	 * @throws Exception If fails to open them.
	 */
	Sessions open(Map<String, Object> settings, AfterDeploymentContext context) throws Exception;

}
