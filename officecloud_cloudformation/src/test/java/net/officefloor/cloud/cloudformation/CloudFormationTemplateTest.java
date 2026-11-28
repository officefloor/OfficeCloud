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

}
