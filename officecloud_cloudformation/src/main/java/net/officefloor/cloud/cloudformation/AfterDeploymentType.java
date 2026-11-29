package net.officefloor.cloud.cloudformation;

import java.util.Map;

/**
 * <p>
 * Runs one type of {@link AfterDeploymentWork}: work a module needs done once
 * the stack exists, which CloudFormation cannot do, such as copying an app
 * client's secret into Parameter Store.
 * <p>
 * The work is saved as data, its type and settings, so a deployer reading the
 * application's files can run it. The module owning the type provides this,
 * found through {@link java.util.ServiceLoader}, so it is listed in
 * <code>META-INF/services/net.officefloor.cloud.cloudformation.AfterDeploymentType</code>.
 * <p>
 * It runs after every deployment, so it must be safe to run again.
 *
 * @author Daniel Sagenschneider
 */
public interface AfterDeploymentType {

	/**
	 * Obtains the type of work this runs, such as <code>s3-cors</code>.
	 *
	 * @return Type.
	 */
	String getType();

	/**
	 * Does the work.
	 *
	 * @param settings Settings of the work, as described.
	 * @param context  {@link AfterDeploymentContext}.
	 * @throws Exception If fails.
	 */
	void run(Map<String, Object> settings, AfterDeploymentContext context) throws Exception;

}
