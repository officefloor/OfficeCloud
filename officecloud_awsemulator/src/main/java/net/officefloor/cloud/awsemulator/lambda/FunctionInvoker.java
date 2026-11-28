package net.officefloor.cloud.awsemulator.lambda;

import java.io.IOException;

/**
 * Invokes a Lambda function with an event.
 *
 * @author Daniel Sagenschneider
 */
@FunctionalInterface
public interface FunctionInvoker {

	/**
	 * Invokes the function.
	 *
	 * @param event Event JSON.
	 * @return Response JSON.
	 * @throws IOException          If fails to invoke.
	 * @throws InterruptedException If interrupted.
	 */
	String invoke(String event) throws IOException, InterruptedException;

}
