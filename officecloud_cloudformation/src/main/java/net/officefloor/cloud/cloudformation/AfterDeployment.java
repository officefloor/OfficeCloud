package net.officefloor.cloud.cloudformation;

/**
 * <p>
 * Work a module needs done once the stack exists, which CloudFormation cannot
 * do, such as copying an app client's secret into Parameter Store.
 * <p>
 * It runs after every deployment, so it must be safe to run again.
 *
 * @author Daniel Sagenschneider
 */
@FunctionalInterface
public interface AfterDeployment {

	/**
	 * Does the work.
	 *
	 * @param context {@link AfterDeploymentContext}.
	 * @throws Exception If fails.
	 */
	void run(AfterDeploymentContext context) throws Exception;

}
