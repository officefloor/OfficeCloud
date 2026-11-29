package net.officefloor.cloud.lambda;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.compile.spi.officefloor.ExternalServiceInput;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.server.http.HttpServer;
import net.officefloor.server.http.HttpServerImplementation;
import net.officefloor.server.http.HttpServerImplementationContext;
import net.officefloor.server.http.HttpServerImplementationFactory;
import net.officefloor.server.http.HttpServerLocation;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.server.http.impl.ProcessAwareServerHttpConnectionManagedObject;

/**
 * {@link HttpServerImplementation} that takes its requests from AWS Lambda.
 * <p>
 * It only takes over when OfficeFloor is opened by {@link OfficeCloudLambda}.
 * Otherwise it hands over to OfficeFloor's own HTTP server, so the same
 * application, with this module on its class path, still runs as a plain web
 * server locally or in a container.
 *
 * @author Daniel Sagenschneider
 */
public class LambdaHttpServerImplementation implements HttpServerImplementation, HttpServerImplementationFactory {

	/**
	 * Receives the details of the HTTP server while {@link OfficeCloudLambda}
	 * opens OfficeFloor.
	 */
	static class Capture {

		HttpServerLocation location;

		@SuppressWarnings("rawtypes")
		ExternalServiceInput<ServerHttpConnection, ProcessAwareServerHttpConnectionManagedObject> input;
	}

	/**
	 * {@link Capture} while {@link OfficeCloudLambda} opens OfficeFloor on this
	 * thread.
	 */
	private static final ThreadLocal<Capture> capture = new ThreadLocal<>();

	/**
	 * Runs the opening of OfficeFloor, capturing its HTTP server.
	 *
	 * @param open Opens OfficeFloor.
	 * @return {@link Capture} with the HTTP server details.
	 * @throws Exception If fails to open.
	 */
	static Capture capture(OpenOfficeFloor open) throws Exception {
		Capture details = new Capture();
		capture.set(details);
		try {
			open.open();
		} finally {
			capture.remove();
		}
		if (details.input == null) {
			throw new IllegalStateException(
					"No HTTP server configured. The application must service HTTP to run behind a function URL.");
		}
		return details;
	}

	/**
	 * Opens OfficeFloor.
	 */
	@FunctionalInterface
	static interface OpenOfficeFloor {
		void open() throws Exception;
	}

	/*
	 * ================= HttpServerImplementationFactory ===================
	 */

	@Override
	public HttpServerImplementation createService(ServiceContext context) throws Throwable {
		return new LambdaHttpServerImplementation();
	}

	/*
	 * ===================== HttpServerImplementation ======================
	 */

	@Override
	public void configureHttpServer(HttpServerImplementationContext context) throws Exception {

		// Describe the hosting, when compiling for a deployment
		LambdaDeployment.describe(context.getOfficeFloorSourceContext());

		// Only describing, so nothing runs: take requests as on Lambda, without
		// setting up a server
		Capture details = capture.get();
		if ((details == null) && AwsDeployment.getCurrent().map(AwsDeployment::isOnlyCollecting).orElse(false)) {
			context.getExternalServiceInput(ProcessAwareServerHttpConnectionManagedObject.class);
			return;
		}

		// Not on Lambda, so run OfficeFloor's own HTTP server
		if (details == null) {
			Class<?> serverClass;
			try {
				serverClass = context.getOfficeFloorSourceContext()
						.loadClass(HttpServer.DEFAULT_HTTP_SERVER_IMPLEMENTATION_CLASS_NAME);
			} catch (Exception | Error ex) {
				throw new IllegalStateException("Not on Lambda, so OfficeFloor's own HTTP server is needed. Add "
						+ "net.officefloor.server:officeserver_default to run the application as a plain web server.");
			}
			HttpServerImplementation server = (HttpServerImplementation) serverClass.getDeclaredConstructor()
					.newInstance();
			server.configureHttpServer(context);
			return;
		}

		// Requests come from Lambda
		details.location = context.getHttpServerLocation();
		details.input = context.getExternalServiceInput(ProcessAwareServerHttpConnectionManagedObject.class);
	}

}
