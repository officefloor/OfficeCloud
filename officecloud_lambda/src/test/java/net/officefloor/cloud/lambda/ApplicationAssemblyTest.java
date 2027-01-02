package net.officefloor.cloud.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import net.officefloor.cloud.cloudformation.Schedules;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.cloud.cloudformation.ApplicationAssembly;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.ComponentDefinition;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.WebAcl;
import net.officefloor.compile.OfficeFloorCompiler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests putting an application together from the definitions of its
 * components, as the key command does.
 *
 * @author Daniel Sagenschneider
 */
public class ApplicationAssemblyTest {

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Compiles the test application into a component's definition, as its build
	 * does.
	 */
	private static ComponentDefinition component(String name, Consumer<CloudFormationTemplate> add,
			String... properties) {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null);
		AwsDeployment.setCurrent(collect);
		DockerTestApplication.describing = true;
		try {
			OfficeFloorCompiler compiler = OfficeFloorCompiler.newOfficeFloorCompiler(null);
			for (int i = 0; i < properties.length; i += 2) {
				compiler.addProperty(properties[i], properties[i + 1]);
			}
			if (compiler.compile("OfficeFloor") == null) {
				throw new IllegalStateException("Failed to compile");
			}
		} finally {
			DockerTestApplication.describing = false;
			AwsDeployment.setCurrent(previous);
		}
		if (add != null) {
			add.accept(collect.getTemplate());
		}
		return ComponentDefinition.read(ComponentDefinition.write(collect.getTemplate(), name));
	}

	/**
	 * Definition of a component only adding WAF rules.
	 */
	private static ComponentDefinition rules(String name, int count) {
		CloudFormationTemplate template = new CloudFormationTemplate();
		for (int i = 0; i < count; i++) {
			WebAcl.of(template).rateLimit(name.replace("-", "") + i, 10, "POST", List.of("/" + name + "/" + i));
		}
		return ComponentDefinition.read(ComponentDefinition.write(template, name));
	}

	private static JsonNode json(CloudFormationTemplate template) {
		return mapper.readTree(template.toJson());
	}

	@Test
	public void sameAsCompilingDirectly() {
		ApplicationAssembly assembly = new ApplicationAssembly(List.of(component("app", null)));

		// Compiled directly, for comparison
		AwsDeployment collect = new AwsDeployment(null, null);
		AwsDeployment.setCurrent(collect);
		DockerTestApplication.describing = true;
		try {
			OfficeFloorCompiler.newOfficeFloorCompiler(null).compile("OfficeFloor");
		} finally {
			DockerTestApplication.describing = false;
			AwsDeployment.setCurrent(null);
		}
		CloudFormationTemplate direct = collect.getTemplate();
		assertEquals(json(direct), json(assembly.getTemplate()));
		for (String stack : new String[] { FrontDoor.EDGE_FIRST_STACK, FrontDoor.EDGE_LAST_STACK }) {
			assertEquals(mapper.readTree(direct.getStacks().get(stack).toJson()),
					mapper.readTree(assembly.getTemplate().getStacks().get(stack).toJson()), stack);
		}
	}

	@Test
	public void frontEndAllowsTheBackEndsBucket() {

		// A front end, as its plugin describes it
		CloudFormationTemplate frontEnd = new CloudFormationTemplate();
		FrontDoor.of(frontEnd).defaultOrigin("FrontEndWeb",
				Map.of("DomainName", "web.s3.amazonaws.com", "S3OriginConfig", Map.of("OriginAccessIdentity", "")),
				Map.of("ViewerProtocolPolicy", "redirect-to-https", "CachePolicyId",
						"658327ea-f89d-4fab-a63d-7e88639e58f6"));
		ComponentDefinition web = ComponentDefinition.read(ComponentDefinition.write(frontEnd, "web"));

		// The back end keeps files in a bucket the browser reaches directly
		ApplicationAssembly assembly = new ApplicationAssembly(List.of(component("app", null), web));
		JsonNode headers = json(assembly.getTemplate()).path("Resources").path(FrontDoor.SECURITY_HEADERS)
				.path("Properties").path("FunctionCode");
		String policy = headers.toString();
		for (String directive : new String[] { "connect-src", "img-src", "media-src" }) {
			assertTrue(policy.contains("; " + directive), directive + " in " + policy);
		}
		assertTrue(policy.contains("https://${BucketFiles.DomainName}"), policy);
		assertTrue(policy.contains("https://${BucketFiles.RegionalDomainName}"), policy);
		assertTrue(policy.startsWith("{\"Fn::Join\""), "Bucket address filled in by CloudFormation: " + policy);
	}

	@Test
	public void eachApplicationKeepsLeastAccess() {
		ComponentDefinition app = component("app", null);
		ComponentDefinition orders = component("orders", (template) -> {
			template.allow(List.of("sqs:SendMessage"), CloudFormationTemplate.getAtt("QueueOrders", "Arn"));
			template.setting("officecloud.orders.queue", "orders");
		}, LambdaDeployment.PROPERTY_NAME, "orders", LambdaDeployment.PROPERTY_PATHS, "/orders/*");
		JsonNode resources = json(new ApplicationAssembly(List.of(app, orders)).getTemplate()).path("Resources");

		// Each role holds only its own component's statements
		String appRole = resources.path("RoleApp").path("Properties").path("Policies").toString();
		String ordersRole = resources.path("RoleOrders").path("Properties").path("Policies").toString();
		assertFalse(appRole.contains("sqs:SendMessage"), appRole);
		assertTrue(ordersRole.contains("sqs:SendMessage"), ordersRole);
		assertTrue(appRole.contains("dynamodb:GetItem") && ordersRole.contains("dynamodb:GetItem"),
				"Both use the shared table");

		// Each function receives only its own component's settings
		String variable = AwsDeployment.environmentVariable("officecloud.orders.queue");
		assertTrue(resources.path("FunctionApp").path("Properties").path("Environment").path("Variables")
				.path(variable).isMissingNode());
		assertEquals("orders", resources.path("FunctionOrders").path("Properties").path("Environment")
				.path("Variables").path(variable).asString());

		// One distribution, both behind it
		JsonNode config = resources.path("Distribution").path("Properties").path("DistributionConfig");
		assertEquals(2, config.path("Origins").size());
		assertEquals("LambdaApp", config.path("DefaultCacheBehavior").path("TargetOriginId").asString());
		assertEquals("/orders/*", config.path("CacheBehaviors").path(0).path("PathPattern").asString());
	}

	@Test
	public void freePlanLimitsEachAddressForAllComponents() {
		// More rules than the Free plan allows, so one rule over all requests
		ApplicationAssembly assembly = new ApplicationAssembly(
				List.of(component("app", null), rules("search", 3), rules("reports", 3)));
		JsonNode rules = mapper.readTree(assembly.getTemplate().getStacks().get(FrontDoor.EDGE_FIRST_STACK).toJson())
				.path("Resources").path(FrontDoor.WEB_ACL).path("Properties").path("Rules");
		assertEquals(1, rules.size(), rules.toString());
		assertEquals(WebAcl.ADDRESS_RULE, rules.path(0).path("Name").asString());
	}

	@Test
	public void overlappingPathsNameComponents() {
		IllegalStateException failure = assertThrows(IllegalStateException.class, () -> new ApplicationAssembly(
				List.of(component("app", null), component("orders", null, LambdaDeployment.PROPERTY_NAME, "orders"))));
		assertTrue(failure.getMessage().contains("of app") && failure.getMessage().contains("of orders"),
				failure.getMessage());
	}

	@Test
	public void componentsNamedOnce() {
		assertThrows(IllegalStateException.class,
				() -> new ApplicationAssembly(List.of(rules("search", 1), rules("search", 1))));
	}

	@Test
	public void writesStacksAndManifest(@TempDir Path directory) throws Exception {
		new ApplicationAssembly(List.of(component("app", null))).write(directory);
		for (String file : new String[] { "EdgeFirst.json", "Main.json", "EdgeLast.json",
				ApplicationAssembly.MANIFEST_FILE }) {
			assertTrue(Files.isRegularFile(directory.resolve(file)), file);
		}
		try (java.util.stream.Stream<Path> files = Files.list(directory)) {
			assertTrue(files.noneMatch((file) -> file.toString().endsWith(".tmp")), "No temporary files left");
		}

		JsonNode manifest = mapper.readTree(Files.readString(directory.resolve(ApplicationAssembly.MANIFEST_FILE)));
		assertEquals(ApplicationAssembly.MANIFEST_FORMAT, manifest.path("Format").asString());
		assertEquals("app", manifest.path("Components").path(0).asString());
		JsonNode stacks = manifest.path("Stacks");
		assertEquals(List.of("EdgeFirst", "Main", "EdgeLast"),
				List.of(stacks.path(0).path("Stack").asString(), stacks.path(1).path("Stack").asString(),
						stacks.path(2).path("Stack").asString()));
		assertEquals("us-east-1", stacks.path(0).path("Region").asString());
		assertTrue(stacks.path(1).path("Region").isMissingNode(), "Application's own Region");
		assertEquals("InputEdgeFirstWebAclArn", stacks.path(1).path("Inputs").path(0).path("Parameter").asString());
		Set<String> parameters = new java.util.HashSet<>();
		stacks.path(1).path("Parameters").forEach((parameter) -> parameters.add(parameter.asString()));
		assertEquals(Set.of("CodeBucket", "CodeKeyApp", FrontDoor.ORIGIN_PARAMETER), parameters,
				"Inputs are given by the stacks before");

		// Hosting left out when run locally, so the run needs no list of its own
		Set<String> notLocal = new java.util.HashSet<>();
		stacks.path(1).path("NotRunLocally").forEach((id) -> notLocal.add(id.asString()));
		assertTrue(notLocal.contains("FunctionApp"), notLocal.toString());
		assertTrue(!notLocal.contains("LogGroupApp"), "Function's logs kept locally");
		assertTrue(manifest.path("Seeds").isArray(), "Seeds always listed");
		assertTrue(manifest.path("SignIns").isArray(), "Sign ins always listed");
	}

	@Test
	public void webhookOfAComponent(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
		Consumer<CloudFormationTemplate> payment = (template) -> FrontDoor.webhook(template, "/api/webhooks/stripe");
		ApplicationAssembly assembly = new ApplicationAssembly(List.of(component("app", payment)));
		JsonNode resources = json(assembly.getTemplate()).path("Resources");
		assertEquals("NONE", resources.path("WebhookUrlApp").path("Properties").path("AuthType").asString());
		assertEquals("DoorKey", resources.path("FunctionApp").path("Properties").path("Environment").path("Variables")
				.path("OFFICECLOUD_DOOR_KEY").path("Ref").asString());

		// The deployer is told to make the secret
		assembly.write(directory);
		JsonNode manifest = mapper
				.readTree(java.nio.file.Files.readString(directory.resolve(ApplicationAssembly.MANIFEST_FILE)));
		List<String> generated = new java.util.ArrayList<>();
		manifest.path("Stacks").forEach((stack) -> stack.path("GeneratedParameters")
				.forEach((name) -> generated.add(stack.path("Stack").asString() + "." + name.asString())));
		assertEquals(List.of("Main.DoorKey"), generated);
	}

	@Test
	public void webhooksOfTwoComponentsRefused() {
		Consumer<CloudFormationTemplate> webhook = (template) -> FrontDoor.webhook(template, "/api/webhooks/stripe");
		CloudFormationTemplate other = new CloudFormationTemplate();
		FrontDoor.webhook(other, "/api/webhooks/other");
		IllegalStateException ex = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
				() -> new ApplicationAssembly(List.of(component("app", webhook),
						ComponentDefinition.read(ComponentDefinition.write(other, "other")))));
		assertTrue(ex.getMessage().contains("app") && ex.getMessage().contains("other"), ex.getMessage());
	}

	@Test
	public void schedulesOfEachComponent(@TempDir Path directory) throws Exception {
		ApplicationAssembly assembly = new ApplicationAssembly(List.of(component("app", (template) -> {
			Schedules.every(template, "/api/schedule/check", Duration.ofHours(1));
			Schedules.every(template, "/api/schedule/check", Duration.ofHours(1)); // same again
			assertThrows(IllegalStateException.class,
					() -> Schedules.every(template, "/api/schedule/check", Duration.ofHours(2)));
			assertThrows(IllegalArgumentException.class,
					() -> Schedules.every(template, "/api/check", Duration.ofHours(1)));
			assertThrows(IllegalArgumentException.class,
					() -> Schedules.every(template, "/api/schedule/quick", Duration.ofSeconds(90)));
		})));
		long rules = json(assembly.getTemplate()).path("Resources").properties().stream()
				.filter((resource) -> resource.getKey().startsWith("Schedule")).count();
		assertEquals(1, rules);

		// Told to the local run, which has no rules
		assembly.write(directory);
		JsonNode schedules = mapper
				.readTree(Files.readString(directory.resolve(ApplicationAssembly.MANIFEST_FILE))).path("Schedules");
		assertEquals("[{\"Minutes\":60,\"Path\":\"/api/schedule/check\"}]",
				"[{\"Minutes\":" + schedules.path(0).path("Minutes").asInt() + ",\"Path\":\""
						+ schedules.path(0).path("Path").asString() + "\"}]");
		assertEquals(1, schedules.size());

		// Nothing of its own to call, though another has
		CloudFormationTemplate alone = new CloudFormationTemplate();
		Schedules.every(alone, "/api/schedule/check", Duration.ofHours(1));
		ComponentDefinition definition = ComponentDefinition.read(ComponentDefinition.write(alone, "alone"));
		assertThrows(IllegalStateException.class,
				() -> new ApplicationAssembly(List.of(component("app", null), definition)));

		// Nothing hosted at all, such as describing a component for its guide
		assertEquals(0, new ApplicationAssembly(List.of(definition)).getTemplate().getResources().size());
	}
}
