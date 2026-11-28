package net.officefloor.cloud.cloudformation;

import java.util.Map;

/**
 * <p>
 * Creates a resource through the API when deploying to AWS Emulator, for a
 * resource type the emulator's CloudFormation does not yet support, such as
 * <code>AWS::DSQL::Cluster</code>.
 * <p>
 * The template a deployment uses is unchanged. Only the copy deployed to the
 * emulator has the resource taken out, and its references replaced with what
 * this created.
 *
 * @author Daniel Sagenschneider
 */
public interface EmulatorStandIn {

	/**
	 * Creates the resource.
	 *
	 * @param properties Properties of the resource, as in the template.
	 * @param context    {@link AfterDeploymentContext}, to make clients.
	 * @return What <code>Ref</code> gives under the key <code>Ref</code>, and each
	 *         attribute <code>Fn::GetAtt</code> may ask for.
	 * @throws Exception If fails to create.
	 */
	Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context) throws Exception;

	/**
	 * Deletes the resource.
	 *
	 * @param created What {@link #create} gave.
	 * @param context {@link AfterDeploymentContext}, to make clients.
	 * @throws Exception If fails to delete.
	 */
	void delete(Map<String, String> created, AfterDeploymentContext context) throws Exception;

}
