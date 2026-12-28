package net.officefloor.cloud.cloudformation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests the {@link CloudFormationTemplate} and {@link AwsDeployment}.
 *
 * @author Daniel Sagenschneider
 */
public class CloudFormationTemplateTest {

	@Test
	public void writesJson() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		template.addResource("Table", "AWS::DynamoDB::Table",
				Map.of("TableName", "a \"quoted\" name", "ProvisionedThroughput", Map.of("ReadCapacityUnits", 5)));
		template.output("TableArn", CloudFormationTemplate.getAtt("Table", "Arn"));
		assertTrue(template.toJson().startsWith("{\"AWSTemplateFormatVersion\":\"2010-09-09\",\"Resources\":{\"Table\":{"
				+ "\"Type\":\"AWS::DynamoDB::Table\",\"Properties\":{"), template.toJson());
		assertTrue(template.toJson().contains("\"TableName\":\"a \\\"quoted\\\" name\""));
		assertTrue(template.toJson().contains("\"ReadCapacityUnits\":5"));
		assertTrue(template.toJson().contains("\"Outputs\":{\"TableArn\":{\"Value\":{\"Fn::GetAtt\":[\"Table\",\"Arn\"]}}}"));
	}

	@Test
	public void sameResourceKeptOnce() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		var first = template.addResource("Table", "AWS::DynamoDB::Table", Map.of("TableName", "t"));
		int version = template.getVersion();
		assertSame(first, template.addResource("Table", "AWS::DynamoDB::Table", Map.of("TableName", "t")));
		assertEquals(version, template.getVersion(), "Nothing new");
		assertThrows(IllegalStateException.class,
				() -> template.addResource("Table", "AWS::DynamoDB::Table", Map.of("TableName", "other")));
	}

	@Test
	public void statementsKeptOnce() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		template.allow(List.of("dynamodb:GetItem"), CloudFormationTemplate.getAtt("Table", "Arn"));
		template.allow(List.of("dynamodb:GetItem"), CloudFormationTemplate.getAtt("Table", "Arn"));
		assertEquals(1, template.getStatements().size());
		assertEquals("2012-10-17", template.policyDocument().get("Version"));
	}

	@Test
	public void secrets() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		template.secretsPath("/officecloud/");
		template.secretsPath("/officecloud/");
		assertThrows(IllegalStateException.class, () -> template.secretsPath("/other/"));
		template.requireSecret("session.key", CloudFormationTemplate.SecretSource.GENERATED_KEY, "Session key");
		template.requireSecret("session.key", CloudFormationTemplate.SecretSource.GENERATED_KEY, "Session key");
		assertThrows(IllegalStateException.class, () -> template.requireSecret("session.key",
				CloudFormationTemplate.SecretSource.PROVIDED, "Session key"));
		assertEquals(1, template.getSecrets().size());
		assertEquals("/officecloud/", template.getSecretsPath());
		assertTrue(!template.isEmpty(), "Secrets alone are something to deploy");
	}

	@Test
	public void replaceResourceForEmulator() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		template.addResource("Cluster", "AWS::DSQL::Cluster", Map.of("DeletionProtectionEnabled", true));
		template.addResource("Role", "AWS::IAM::Role",
				Map.of("Resource", CloudFormationTemplate.getAtt("Cluster", "ResourceArn"))).dependsOn("Cluster");
		template.setting("cluster", CloudFormationTemplate.ref("Cluster"));
		CloudFormationTemplate copy = template.copy();
		copy.replaceResource("Cluster", Map.of("Ref", "abc123", "ResourceArn", "arn:aws:dsql:abc123"));

		// Copy uses what was created
		assertTrue(!copy.getResources().containsKey("Cluster"));
		assertEquals("arn:aws:dsql:abc123", copy.getResources().get("Role").getProperties().get("Resource"));
		assertEquals("abc123", copy.getSettings().get("cluster"));
		assertTrue(!copy.toJson().contains("DependsOn"), "No longer depends on what is not in the stack");

		// Template a deployment uses is unchanged
		assertTrue(template.getResources().containsKey("Cluster"));
		assertEquals(CloudFormationTemplate.ref("Cluster"), template.getSettings().get("cluster"));
	}

	@Test
	public void keptIsMarkedForTheDeployer() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		template.addResource("Pool", "AWS::Cognito::UserPool", Map.of("UserPoolName", "people")).kept();
		template.addResource("Client", "AWS::Cognito::UserPoolClient", Map.of("UserPoolId", CloudFormationTemplate.ref("Pool")));
		assertTrue(template.getResources().get("Pool").isKept());
		assertTrue(!template.getResources().get("Client").isKept());
		String json = template.toJson();
		assertTrue(json.contains("\"Metadata\":{\"" + CloudFormationTemplate.KEPT_METADATA + "\":true}"), json);
		assertEquals(1, json.split("\"Metadata\"", -1).length - 1, "Only the pool is kept");
		assertTrue(template.copy().getResources().get("Pool").isKept(), "Kept in a copy");
	}

	@Test
	public void logicalIds() {
		assertEquals("TableOfficecloudSessions", CloudFormationTemplate.logicalId("Table", "officecloud_sessions"));
		assertEquals("TableTestSessionsV2", CloudFormationTemplate.logicalId("Table", "test-sessions.v2"));
	}

	@Test
	public void adjust() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		template.addResource("Table", "AWS::DynamoDB::Table", Map.of("Capacity", 5));
		template.adjust("AWS::DynamoDB::Table", (properties) -> properties.put("Capacity", 25));
		assertEquals(25, template.getResources().get("Table").getProperties().get("Capacity"));
	}

	@Test
	public void deploysOnlyWhenChanged() throws Exception {
		int[] deploys = { 0 };
		AwsDeployment deployment = new AwsDeployment(null, (template) -> deploys[0]++);
		deployment.ensureDeployed();
		assertEquals(0, deploys[0], "Nothing to deploy");
		deployment.getTemplate().addResource("Table", "AWS::DynamoDB::Table", Map.of());
		deployment.ensureDeployed();
		deployment.ensureDeployed();
		assertEquals(1, deploys[0], "Once while unchanged");
		deployment.getTemplate().addResource("Other", "AWS::DynamoDB::Table", Map.of());
		deployment.ensureDeployed();
		assertEquals(2, deploys[0], "Again once changed");
	}

	@Test
	public void current() {
		AwsDeployment deployment = new AwsDeployment(null, null);
		try {
			AwsDeployment.setCurrent(deployment);
			assertSame(deployment, AwsDeployment.getCurrent().get());
		} finally {
			AwsDeployment.setCurrent(null);
		}
		assertTrue(AwsDeployment.getCurrent().isEmpty());
	}

	@Test
	public void relatedStacksPassOutputs() {
		CloudFormationTemplate main = new CloudFormationTemplate();
		CloudFormationTemplate edge = main.stack("Edge", CloudFormationTemplate.US_EAST_1);
		assertSame(edge, main.stack("Edge", CloudFormationTemplate.US_EAST_1), "Created once");
		assertThrows(IllegalStateException.class, () -> main.stack("Edge", "eu-west-1"));
		int version = main.getVersion();
		edge.addResource("Acl", "AWS::WAFv2::WebACL", Map.of("Scope", "CLOUDFRONT"));
		assertTrue(main.getVersion() > version, "Change in a related stack changes the deployment");
		edge.output("AclArn", CloudFormationTemplate.getAtt("Acl", "Arn"));
		main.addResource("Distribution", "AWS::CloudFront::Distribution",
				Map.of("WebACLId", main.input("Edge", "AclArn")));
		assertTrue(main.toJson().contains("\"InputEdgeAclArn\":{\"Type\":\"String\""), main.toJson());
		assertEquals(List.of("Edge", CloudFormationTemplate.MAIN_STACK),
				main.getDeploymentOrder().stream().map(CloudFormationTemplate::getStackKey).toList());

		// Copy keeps the related stacks, separate from the original
		CloudFormationTemplate copy = main.copy();
		CloudFormationTemplate copyEdge = copy.getStacks().get("Edge");
		copyEdge.replaceResource("Acl", Map.of("Arn", "emulator"));
		assertTrue(edge.getResources().containsKey("Acl"), "Original unchanged");
		assertEquals(CloudFormationTemplate.US_EAST_1, copyEdge.getRegion().orElse(null));
		assertEquals(1, copy.getInputs().size());
	}

	@Test
	public void stacksCannotNeedEachOther() {
		CloudFormationTemplate main = new CloudFormationTemplate();
		CloudFormationTemplate edge = main.stack("Edge", CloudFormationTemplate.US_EAST_1);
		edge.input(CloudFormationTemplate.MAIN_STACK, "DistributionId");
		main.input("Edge", "AclArn");
		assertThrows(IllegalStateException.class, () -> main.getDeploymentOrder());
	}

}
