package net.officefloor.cloud.database;

import java.util.List;
import java.util.Map;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.EmulatorStandIn;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.dsql.DsqlClient;
import software.amazon.awssdk.services.dsql.model.ClusterStatus;
import software.amazon.awssdk.services.dsql.model.GetClusterResponse;

/**
 * <p>
 * Describes the Aurora DSQL cluster for a database in the
 * {@link CloudFormationTemplate}.
 * <p>
 * Deletion protection is on, so a mistake in a stack cannot delete the data.
 * DSQL has a lasting free allowance, and costs nothing while idle.
 *
 * @author Daniel Sagenschneider
 */
public class DsqlDeployment {

	/**
	 * Resource type of a DSQL cluster.
	 */
	public static final String CLUSTER_TYPE = "AWS::DSQL::Cluster";

	/**
	 * Obtains the setting holding the cluster identifier, which the stack
	 * creates.
	 *
	 * @param cluster Logical name of the cluster.
	 * @return Name of the setting.
	 */
	public static String clusterSetting(String cluster) {
		return "officecloud.database." + cluster + ".cluster";
	}

	/**
	 * Describes the cluster.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param cluster  Logical name of the cluster, such as <code>database</code>.
	 * @param username Database user the application signs in as.
	 */
	public static void describe(CloudFormationTemplate template, String cluster, String username) {
		String id = CloudFormationTemplate.logicalId("Cluster", cluster);
		template.addResource(id, CLUSTER_TYPE, Map.of("DeletionProtectionEnabled", true));
		template.emulatorStandIn(CLUSTER_TYPE, new ClusterStandIn());
		template.setting(clusterSetting(cluster), CloudFormationTemplate.ref(id));
		template.allow(List.of(DsqlDataSource.ADMIN_USERNAME.equals(username) ? "dsql:DbConnectAdmin" : "dsql:DbConnect"),
				CloudFormationTemplate.getAtt(id, "ResourceArn"));
	}

	/**
	 * Creates the cluster through the DSQL API in AWS Emulator, whose
	 * CloudFormation does not yet support DSQL clusters.
	 */
	private static class ClusterStandIn implements EmulatorStandIn {

		@Override
		public Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context)
				throws Exception {
			boolean isProtected = Boolean.TRUE.equals(properties.get("DeletionProtectionEnabled"));
			try (DsqlClient dsql = client(context)) {
				String identifier = dsql.createCluster((request) -> request.deletionProtectionEnabled(isProtected))
						.identifier();
				GetClusterResponse cluster = dsql.getCluster((request) -> request.identifier(identifier));
				for (int i = 0; (i < 120) && (cluster.status() != ClusterStatus.ACTIVE); i++) {
					Thread.sleep(250);
					cluster = dsql.getCluster((request) -> request.identifier(identifier));
				}
				return Map.of("Ref", identifier, "Identifier", identifier, "ResourceArn", cluster.arn());
			}
		}

		@Override
		public void delete(Map<String, String> created, AfterDeploymentContext context) throws Exception {
			try (DsqlClient dsql = client(context)) {
				dsql.deleteCluster((request) -> request.identifier(created.get("Ref")));
			}
		}

		private static DsqlClient client(AfterDeploymentContext context) {
			return context.configure(DsqlClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder())).build();
		}
	}

	/**
	 * All access is static.
	 */
	private DsqlDeployment() {
	}

}
