package net.officefloor.cloud.cloudformation;

import java.nio.file.Path;
import java.util.Map;

import com.sun.net.httpserver.HttpHandler;

/**
 * <p>
 * Stands in, while the application runs locally on AWS Emulator, for a service
 * the emulator does not serve, such as Cognito's own sign in page and the third
 * party it signs in through. Each module serves its own types, found on the
 * class path as a {@link java.util.ServiceLoader} service.
 * <p>
 * Never used once deployed to AWS.
 *
 * @author Daniel Sagenschneider
 */
public interface LocalStandInType {

	/**
	 * A stand in started for a local run.
	 */
	interface Started extends AutoCloseable {

		/**
		 * Obtains what is served on the application's own origin, by path below
		 * the root, ending with <code>/</code>, such as <code>/.local/signin/</code>.
		 *
		 * @return {@link HttpHandler} by path.
		 */
		Map<String, HttpHandler> getRoutes();

		/**
		 * Obtains what the application's function is given in its environment, so
		 * it uses the stand in.
		 *
		 * @return Environment variables.
		 */
		Map<String, String> getEnvironment();

		@Override
		default void close() throws Exception {
			// Nothing to stop by default
		}
	}

	/**
	 * Obtains the type served.
	 *
	 * @return Type, such as <code>cognito-sign-in</code>.
	 */
	String getType();

	/**
	 * Starts the stand in, once the application is deployed to the emulator and
	 * its seed data loaded.
	 *
	 * @param settings Settings of the stand in.
	 * @param seed     The application's seed folder.
	 * @param context  {@link AfterDeploymentContext} of what was deployed. Its
	 *                 {@link FrontDoor#ORIGIN_SETTING} is the application's local
	 *                 origin.
	 * @return {@link Started}.
	 * @throws Exception If fails to start.
	 */
	Started start(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception;

}
