package net.officefloor.cloud.cloudformation;

import java.util.List;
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
 * It runs on every deployment, after the stacks unless
 * {@link #isBeforeStacks(Map, AfterDeploymentContext)}, so it must be safe to
 * run again.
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
	 * Obtains what to ask the person deploying, before anything is deployed, so
	 * a poor answer fails in seconds rather than after the stacks. Nothing is
	 * asked by default.
	 *
	 * @param settings Settings of the work, as described.
	 * @param deployed {@link AfterDeploymentContext} of what is already
	 *                 deployed, so the work asks only when it needs to, or
	 *                 <code>null</code> when the application is not yet
	 *                 deployed.
	 * @return {@link AfterDeploymentAsk} instances.
	 * @throws Exception If fails to find what is needed.
	 */
	default List<AfterDeploymentAsk> getAsks(Map<String, Object> settings, AfterDeploymentContext deployed)
			throws Exception {
		return List.of();
	}

	/**
	 * <p>
	 * Indicates whether the work runs before the stacks are deployed, rather
	 * than after. Such as migrating a database, so a stack that fails leaves the
	 * code that is live running on a schema it ignores the additions of.
	 * <p>
	 * Asked only when the application is already deployed. On its first deploy
	 * the work always runs after the stacks, which make what it works on. After
	 * by default.
	 *
	 * @param settings Settings of the work, as described.
	 * @param deployed {@link AfterDeploymentContext} of what is already
	 *                 deployed.
	 * @return <code>true</code> to run before the stacks.
	 * @throws Exception If fails to find what is needed.
	 */
	default boolean isBeforeStacks(Map<String, Object> settings, AfterDeploymentContext deployed) throws Exception {
		return false;
	}

	/**
	 * Reads what the work keeps in AWS, only reading, such as the migrations
	 * applied to a database, so what is deployed can be checked against.
	 * Nothing by default.
	 *
	 * @param settings Settings of the work, as described.
	 * @param deployed {@link AfterDeploymentContext} of what is deployed.
	 * @return What is kept, as data, or <code>null</code> when the work keeps
	 *         nothing to read.
	 * @throws Exception If fails to read.
	 */
	default Map<String, Object> read(Map<String, Object> settings, AfterDeploymentContext deployed)
			throws Exception {
		return null;
	}

	/**
	 * Indicates whether the application has people who sign in, kept by this
	 * work, and none of them is an administrator, so the person is asked to
	 * add one. Only reading.
	 *
	 * @param settings Settings of the work, as described.
	 * @param deployed {@link AfterDeploymentContext} of what is deployed.
	 * @return <code>true</code> if an administrator is needed,
	 *         <code>false</code> if not, or <code>null</code> when the work keeps
	 *         no people.
	 * @throws Exception If fails to read.
	 */
	default Boolean isAdministratorNeeded(Map<String, Object> settings, AfterDeploymentContext deployed)
			throws Exception {
		return null;
	}

	/**
	 * Does the work.
	 *
	 * @param settings Settings of the work, as described.
	 * @param context  {@link AfterDeploymentContext}.
	 * @throws Exception If fails.
	 */
	void run(Map<String, Object> settings, AfterDeploymentContext context) throws Exception;

}
