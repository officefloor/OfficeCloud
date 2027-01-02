package net.officefloor.cloud.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.WebAcl;
import net.officefloor.cloud.s3.S3FileStoreDeployment;
import net.officefloor.compile.OfficeFloorCompiler;
import net.officefloor.frame.api.source.SourceProperties;
import net.officefloor.frame.impl.construct.source.SourcePropertiesImpl;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests the hosting {@link LambdaDeployment} describes while compiling, without
 * AWS.
 *
 * @author Daniel Sagenschneider
 */
public class LambdaDeploymentTest {

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Compiles the test application for a deployment, as the deploy tool does.
	 */
	private static CloudFormationTemplate compile(String... properties) {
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
		return collect.getTemplate();
	}

	private static JsonNode json(CloudFormationTemplate template) {
		return mapper.readTree(template.toJson());
	}

	@Test
	public void function() {
		JsonNode function = json(compile()).path("Resources").path("FunctionApp");
		assertEquals("AWS::Lambda::Function", function.path("Type").asString());
		JsonNode properties = function.path("Properties");
		assertEquals("java21", properties.path("Runtime").asString());
		assertEquals("net.officefloor.cloud.lambda.OfficeCloudLambda::handleRequest",
				properties.path("Handler").asString());
		assertEquals("arm64", properties.path("Architectures").path(0).asString());
		assertEquals(512, properties.path("MemorySize").asInt());
		assertEquals(30, properties.path("Timeout").asInt());
		assertEquals("CodeBucket", properties.path("Code").path("S3Bucket").path("Ref").asString());
		assertEquals("CodeKeyApp", properties.path("Code").path("S3Key").path("Ref").asString());
		assertEquals("LogGroupApp", properties.path("LoggingConfig").path("LogGroup").path("Ref").asString());
		assertTrue(properties.path("ReservedConcurrentExecutions").isMissingNode(), "No limit by default");
	}

	@Test
	public void codeLocationGivenByDeployer() {
		JsonNode parameters = json(compile()).path("Parameters");
		assertEquals(Set.of("CodeBucket", "CodeKeyApp", "InputEdgeFirstWebAclArn", FrontDoor.ORIGIN_PARAMETER),
				Set.copyOf(parameters.propertyNames()));
	}

	@Test
	public void applicationAddressGivenByDeployer() {
		JsonNode template = json(compile());

		// Until CloudFront gives it, a placeholder, so the stack can be created
		JsonNode origin = template.path("Parameters").path(FrontDoor.ORIGIN_PARAMETER);
		assertEquals(FrontDoor.UNKNOWN_ORIGIN, origin.path("Default").asString());

		// Every function has it, from the parameter, never from the distribution
		JsonNode variables = template.path("Resources").path("FunctionApp").path("Properties").path("Environment")
				.path("Variables");
		assertEquals(FrontDoor.ORIGIN_PARAMETER,
				variables.path(AwsDeployment.environmentVariable(FrontDoor.ORIGIN_SETTING)).path("Ref").asString());
		assertEquals("OFFICECLOUD_ORIGIN", AwsDeployment.environmentVariable(FrontDoor.ORIGIN_SETTING));
	}

	@Test
	public void settingsAsEnvironmentVariables() {
		JsonNode variables = json(compile()).path("Resources").path("FunctionApp").path("Properties")
				.path("Environment").path("Variables");
		String bucket = AwsDeployment.environmentVariable(S3FileStoreDeployment.bucketSetting("files"));
		assertEquals("BucketFiles", variables.path(bucket).path("Ref").asString(), "Stack setting");
		assertEquals(LambdaDeployment.JAVA_TOOL_OPTIONS, variables.path("JAVA_TOOL_OPTIONS").asString());
	}

	@Test
	public void roleHoldsOnlyWhatModulesDeclared() {
		JsonNode role = json(compile()).path("Resources").path("RoleApp");
		assertEquals("lambda.amazonaws.com", role.path("Properties").path("AssumeRolePolicyDocument")
				.path("Statement").path(0).path("Principal").path("Service").asString());
		JsonNode policies = role.path("Properties").path("Policies");
		assertEquals(2, policies.size());

		// Own logs only
		JsonNode logs = policies.path(0).path("PolicyDocument").path("Statement").path(0);
		assertEquals("LogGroupApp", logs.path("Resource").path("Fn::GetAtt").path(0).asString());

		// The modules' statements: the table and the bucket
		String application = policies.path(1).path("PolicyDocument").toString();
		assertTrue(application.contains("dynamodb:GetItem"), application);
		assertTrue(application.contains("TableLambdaItems"), application);
		assertTrue(application.contains("s3:PutObject"), application);
		assertTrue(application.contains("BucketFiles"), application);
	}

	@Test
	public void logsKeptForLimitedTime() {
		JsonNode logGroup = json(compile()).path("Resources").path("LogGroupApp").path("Properties");
		assertEquals(30, logGroup.path("RetentionInDays").asInt());
		assertEquals("/aws/lambda/${AWS::StackName}-app", logGroup.path("LogGroupName").path("Fn::Sub").asString());
	}

	@Test
	public void hostingLeftOutLocally() {
		CloudFormationTemplate template = compile();
		template.toJson(); // completes, adding the distribution

		// Only what the function uses runs locally: its log group and role, and
		// the table and files the test application uses
		java.util.Set<String> local = new java.util.HashSet<>(template.getResources().keySet());
		local.removeAll(template.getNotRunLocally());
		assertEquals(java.util.Set.of(LambdaDeployment.logGroupId("app"), LambdaDeployment.roleId("app"),
				"TableLambdaItems", "BucketFiles", "BucketFilesPolicy"), local);
		assertTrue(template.getNotRunLocally().containsAll(java.util.List.of("FunctionApp", "VersionApp", "AliasApp", "KeepApp", "PermissionKeepApp",
				"UrlApp", "PermissionUrlApp", "PermissionInvokeApp", "OriginAccessApp", "Distribution")));

		// Stacks in us-east-1 are all hosting
		for (CloudFormationTemplate stack : template.getStacks().values()) {
			assertEquals(stack.getResources().keySet(), new java.util.HashSet<>(stack.getNotRunLocally()),
					stack.getStackKey());
		}
	}

	@Test
	public void onlyCloudFrontMayCall() {
		JsonNode resources = json(compile()).path("Resources");
		assertEquals("AWS_IAM", resources.path("UrlApp").path("Properties").path("AuthType").asString());
		for (String permission : new String[] { "PermissionUrlApp", "PermissionInvokeApp" }) {
			JsonNode properties = resources.path(permission).path("Properties");
			assertEquals("cloudfront.amazonaws.com", properties.path("Principal").asString(), permission);
			assertEquals("AliasApp", properties.path("FunctionName").path("Ref").asString(), "On the alias");
			assertEquals("arn:${AWS::Partition}:cloudfront::${AWS::AccountId}:distribution/${Distribution}",
					properties.path("SourceArn").path("Fn::Sub").asString(), permission);
		}
		assertEquals("lambda:InvokeFunctionUrl",
				resources.path("PermissionUrlApp").path("Properties").path("Action").asString());
		assertEquals("lambda:InvokeFunction",
				resources.path("PermissionInvokeApp").path("Properties").path("Action").asString());
		JsonNode access = resources.path("OriginAccessApp").path("Properties").path("OriginAccessControlConfig");
		assertEquals("lambda", access.path("OriginAccessControlOriginType").asString());
		assertEquals("always", access.path("SigningBehavior").asString());
	}

	@Test
	public void resumedFromSnapshot() {
		JsonNode resources = json(compile()).path("Resources");
		assertEquals("PublishedVersions", resources.path("FunctionApp").path("Properties").path("SnapStart")
				.path("ApplyOn").asString());

		// Version, published with its snapshot
		JsonNode version = resources.path("VersionApp");
		assertEquals("AWS::Lambda::Version", version.path("Type").asString());
		assertEquals("FunctionApp", version.path("Properties").path("FunctionName").path("Ref").asString());
		JsonNode description = version.path("Properties").path("Description").path("Fn::Join").path(1);
		assertEquals(16, description.path(0).asString().length(), "Hash of the function's properties");
		java.util.List<String> named = new java.util.ArrayList<>();
		for (int i = 1; i < description.size(); i++) {
			named.add(description.path(i).path("Ref").asString());
		}
		assertTrue(named.contains(LambdaDeployment.codeKeyParameter("app")), "Changes with the code: " + named);

		// Alias that is live, on the version, called by CloudFront through its URL
		JsonNode alias = resources.path("AliasApp").path("Properties");
		assertEquals(LambdaDeployment.ALIAS, alias.path("Name").asString());
		assertEquals("VersionApp", alias.path("FunctionVersion").path("Fn::GetAtt").path(0).asString());
		assertEquals("Version", alias.path("FunctionVersion").path("Fn::GetAtt").path(1).asString());
		JsonNode url = resources.path("UrlApp");
		assertEquals(LambdaDeployment.ALIAS, url.path("Properties").path("Qualifier").asString());
		assertEquals("AliasApp", url.path("DependsOn").path(0).asString());
	}

	@Test
	public void snapshotKept() {
		JsonNode resources = json(compile()).path("Resources");
		JsonNode rule = resources.path("KeepApp");
		assertEquals("AWS::Events::Rule", rule.path("Type").asString());
		assertEquals(LambdaDeployment.KEEP_SCHEDULE, rule.path("Properties").path("ScheduleExpression").asString());
		assertEquals("AliasApp",
				rule.path("Properties").path("Targets").path(0).path("Arn").path("Ref").asString(), "Calls the alias");
		JsonNode permission = resources.path("PermissionKeepApp").path("Properties");
		assertEquals("events.amazonaws.com", permission.path("Principal").asString());
		assertEquals("AliasApp", permission.path("FunctionName").path("Ref").asString());
		assertEquals("KeepApp", permission.path("SourceArn").path("Fn::GetAtt").path(0).asString());
	}

	@Test
	public void versionChangesWithSettings() {
		String first = json(compile()).path("Resources").path("VersionApp").path("Properties").path("Description")
				.toString();
		assertEquals(first, json(compile()).path("Resources").path("VersionApp").path("Properties")
				.path("Description").toString(), "Same settings, same version");
		String changed = json(compile(LambdaDeployment.PROPERTY_MEMORY, "1024")).path("Resources").path("VersionApp")
				.path("Properties").path("Description").toString();
		assertNotEquals(first, changed, "New version for new settings");
	}

	@Test
	public void withoutFrontEndServesEveryPath() {
		JsonNode template = json(compile());
		JsonNode config = template.path("Resources").path("Distribution").path("Properties")
				.path("DistributionConfig");
		JsonNode behaviour = config.path("DefaultCacheBehavior");
		assertEquals("LambdaApp", behaviour.path("TargetOriginId").asString());
		assertEquals(FrontDoor.CACHING_DISABLED, behaviour.path("CachePolicyId").asString());
		assertEquals(FrontDoor.ALL_VIEWER_EXCEPT_HOST_HEADER, behaviour.path("OriginRequestPolicyId").asString());
		assertTrue(config.path("CacheBehaviors").isMissingNode());
		JsonNode origin = config.path("Origins").path(0);
		assertEquals("OriginAccessApp", origin.path("OriginAccessControlId").path("Fn::GetAtt").path(0).asString());
		assertEquals("https-only", origin.path("CustomOriginConfig").path("OriginProtocolPolicy").asString());
		assertEquals("https://${Distribution.DomainName}",
				template.path("Outputs").path(FrontDoor.ADDRESS_OUTPUT).path("Value").path("Fn::Sub").asString());
	}

	@Test
	public void frontEndTakesOtherPaths() {
		CloudFormationTemplate template = compile();
		FrontDoor.of(template).defaultOrigin("FrontEnd", Map.of("DomainName", "files.example.com"),
				Map.of("ViewerProtocolPolicy", "redirect-to-https"));
		JsonNode config = json(template).path("Resources").path("Distribution").path("Properties")
				.path("DistributionConfig");
		assertEquals("FrontEnd", config.path("DefaultCacheBehavior").path("TargetOriginId").asString());
		JsonNode behaviours = config.path("CacheBehaviors");
		assertEquals(2, behaviours.size());
		assertEquals("/auth/*", behaviours.path(0).path("PathPattern").asString());
		assertEquals("/api/*", behaviours.path(1).path("PathPattern").asString());
		assertEquals("LambdaApp", behaviours.path(1).path("TargetOriginId").asString());
	}

	@Test
	public void configured() {
		JsonNode resources = json(compile(LambdaDeployment.PROPERTY_NAME, "orders", LambdaDeployment.PROPERTY_MEMORY,
				"1024", LambdaDeployment.PROPERTY_TIMEOUT, "10", LambdaDeployment.PROPERTY_ARCHITECTURE, "x86_64",
				LambdaDeployment.PROPERTY_LOG_RETENTION_DAYS, "7", LambdaDeployment.PROPERTY_CONCURRENCY, "5"))
				.path("Resources");
		JsonNode function = resources.path("FunctionOrders").path("Properties");
		assertEquals(1024, function.path("MemorySize").asInt());
		assertEquals(10, function.path("Timeout").asInt());
		assertEquals("x86_64", function.path("Architectures").path(0).asString());
		assertEquals(5, function.path("ReservedConcurrentExecutions").asInt());
		assertEquals(7, resources.path("LogGroupOrders").path("Properties").path("RetentionInDays").asInt());
	}

	@Test
	public void badConfiguration() {
		for (String[] bad : new String[][] { { LambdaDeployment.PROPERTY_NAME, "Has Spaces" },
				{ LambdaDeployment.PROPERTY_MEMORY, "64" }, { LambdaDeployment.PROPERTY_TIMEOUT, "901" },
				{ LambdaDeployment.PROPERTY_ARCHITECTURE, "sparc" }, { LambdaDeployment.PROPERTY_CONCURRENCY, "0" },
				{ LambdaDeployment.PROPERTY_PATHS, "api/*" },
				{ LambdaDeployment.PROPERTY_WEBHOOKS, "/api/orders" },
				{ LambdaDeployment.PROPERTY_WEBHOOKS, "/api/webhooks/../orders" }, { FrontDoor.PROPERTY_PLAN, "pro" } }) {
			SourceProperties source = new SourcePropertiesImpl(bad[0], bad[1]);
			assertThrows(IllegalArgumentException.class, () -> new LambdaDeployment.Configuration(source), bad[0]);
		}
	}

	@Test
	public void notDescribedWithoutDeployment() {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment.setCurrent(null);
		try {
			LambdaDeployment.describe(new SourcePropertiesImpl());
			assertNull(AwsDeployment.getCurrent().orElse(null));
		} finally {
			AwsDeployment.setCurrent(previous);
		}
	}

	/**
	 * Obtains a related stack of the template, once completed.
	 */
	private static JsonNode stack(CloudFormationTemplate template, String key) {
		template.complete();
		return mapper.readTree(template.getStacks().get(key).toJson());
	}

	@Test
	public void wafAlwaysOnInUsEast1() {
		CloudFormationTemplate template = compile();
		JsonNode acl = stack(template, FrontDoor.EDGE_FIRST_STACK).path("Resources").path(FrontDoor.WEB_ACL);
		assertEquals(CloudFormationTemplate.US_EAST_1,
				template.getStacks().get(FrontDoor.EDGE_FIRST_STACK).getRegion().orElse(null));
		assertEquals("AWS::WAFv2::WebACL", acl.path("Type").asString());
		assertEquals("CLOUDFRONT", acl.path("Properties").path("Scope").asString());
		assertTrue(acl.path("Properties").path("DefaultAction").has("Allow"));

		// Distribution uses it, given the first stack's output
		JsonNode config = json(template).path("Resources").path("Distribution").path("Properties")
				.path("DistributionConfig");
		assertEquals("InputEdgeFirstWebAclArn", config.path("WebACLId").path("Ref").asString());
	}

	@Test
	public void atItsOwnDomain() {
		CloudFormationTemplate template = compile(FrontDoor.PROPERTY_DOMAIN, "Bloom-Shop.com",
				FrontDoor.PROPERTY_HOSTED_ZONE, "/hostedzone/Z0123456789ABCDEFGHIJ");

		// Its certificate from us-east-1, checked through the domain's hosted zone
		JsonNode first = stack(template, FrontDoor.EDGE_FIRST_STACK);
		JsonNode certificate = first.path("Resources").path(FrontDoor.CERTIFICATE);
		assertEquals("AWS::CertificateManager::Certificate", certificate.path("Type").asString());
		assertEquals("bloom-shop.com", certificate.path("Properties").path("DomainName").asString());
		assertEquals("DNS", certificate.path("Properties").path("ValidationMethod").asString());
		assertEquals("Z0123456789ABCDEFGHIJ", certificate.path("Properties").path("DomainValidationOptions").path(0)
				.path("HostedZoneId").asString());
		assertEquals(FrontDoor.CERTIFICATE, first.path("Outputs").path(FrontDoor.CERTIFICATE_ARN_OUTPUT).path("Value")
				.path("Ref").asString());

		// The distribution answering at it, with the records sending it there
		JsonNode main = json(template);
		JsonNode config = main.path("Resources").path(FrontDoor.DISTRIBUTION).path("Properties")
				.path("DistributionConfig");
		assertEquals("bloom-shop.com", config.path("Aliases").path(0).asString());
		assertEquals("sni-only", config.path("ViewerCertificate").path("SslSupportMethod").asString());
		assertTrue(config.path("ViewerCertificate").path("AcmCertificateArn").has("Ref"),
				config.path("ViewerCertificate").toString());
		for (String[] record : new String[][] { { FrontDoor.DOMAIN_RECORD, "A" }, { FrontDoor.DOMAIN_RECORD_IPV6, "AAAA" } }) {
			JsonNode properties = main.path("Resources").path(record[0]).path("Properties");
			assertEquals(record[1], properties.path("Type").asString());
			assertEquals("Z0123456789ABCDEFGHIJ", properties.path("HostedZoneId").asString());
			assertEquals(FrontDoor.CLOUDFRONT_HOSTED_ZONE, properties.path("AliasTarget").path("HostedZoneId").asString());
		}
		assertEquals("https://bloom-shop.com",
				main.path("Outputs").path(FrontDoor.ADDRESS_OUTPUT).path("Value").asString());

		// All hosting, so left out when run locally
		for (String id : new String[] { FrontDoor.DOMAIN_RECORD, FrontDoor.DOMAIN_RECORD_IPV6 }) {
			assertFalse(template.getResources().get(id).isRunLocally(), id);
		}
		assertFalse(template.getStacks().get(FrontDoor.EDGE_FIRST_STACK).getResources().get(FrontDoor.CERTIFICATE)
				.isRunLocally());
	}

	@Test
	public void domainKeptInItsSettingsFile() {
		Map<String, String> file = Map.of(LambdaDeployment.DOMAIN_SETTING, "bloom-shop.com",
				LambdaDeployment.HOSTED_ZONE_SETTING, "Z0123456789ABCDEFGHIJ");
		assertEquals("officecloud/lambda.properties", LambdaDeployment.SETTINGS_FILE);
		assertEquals(new FrontDoor.Domain("bloom-shop.com", "Z0123456789ABCDEFGHIJ"), new LambdaDeployment.Configuration(
				new net.officefloor.frame.impl.construct.source.SourcePropertiesImpl(), file).domain);

		// A property given overrides it
		net.officefloor.frame.impl.construct.source.SourcePropertiesImpl properties = new net.officefloor.frame.impl.construct.source.SourcePropertiesImpl();
		properties.addProperty(FrontDoor.PROPERTY_DOMAIN, "");
		assertNull(new LambdaDeployment.Configuration(properties, file).domain, "Overridden");
		assertNull(new LambdaDeployment.Configuration(new net.officefloor.frame.impl.construct.source.SourcePropertiesImpl(),
				Map.of()).domain, "None");
	}

	@Test
	public void domainMustBeValid() {
		for (String[] given : new String[][] { { "https://bloom-shop.com", "Z0123" }, { "bloom shop", "Z0123" },
				{ "bloom-shop.com", "" }, { "bloom-shop.com", "not-a-zone" } }) {
			IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
					() -> FrontDoor.Domain.parse(given[0], given[1]), given[0] + " " + given[1]);
			assertTrue(failure.getMessage().startsWith("Property officecloud.domain"), failure.getMessage());
		}
		assertNull(FrontDoor.Domain.parse(" ", null), "None");
	}

	@Test
	public void componentsAddRules() {
		// Pay as you go, as only then may a rule match the request
		CloudFormationTemplate template = compile(FrontDoor.PROPERTY_PLAN, "none");
		WebAcl.of(template).rateLimit("Orders", 50, "POST", List.of("/api/orders"));
		JsonNode rule = stack(template, FrontDoor.EDGE_FIRST_STACK).path("Resources").path(FrontDoor.WEB_ACL)
				.path("Properties").path("Rules").path(0);
		assertEquals("Orders", rule.path("Name").asString());
		assertEquals(0, rule.path("Priority").asInt());
		JsonNode rate = rule.path("Statement").path("RateBasedStatement");
		assertEquals(50, rate.path("Limit").asInt());
		assertEquals(300, rate.path("EvaluationWindowSec").asInt());
		assertEquals("IP", rate.path("AggregateKeyType").asString());
		String scope = rate.path("ScopeDownStatement").toString();
		assertTrue(scope.contains("\"SearchString\":\"POST\""), scope);
		assertTrue(scope.contains("\"SearchString\":\"/api/orders\""), scope);
	}

	@Test
	public void freePlanLimitsEachAddress() {
		// The Free plan has no byte match, so one rule over all requests
		CloudFormationTemplate template = compile();
		for (int i = 0; i < 6; i++) {
			WebAcl.of(template).rateLimit("Rule" + i, 10, "POST", List.of("/api/rule" + i));
		}
		JsonNode rules = stack(template, FrontDoor.EDGE_FIRST_STACK).path("Resources").path(FrontDoor.WEB_ACL)
				.path("Properties").path("Rules");
		assertEquals(1, rules.size(), rules.toString());
		assertEquals(WebAcl.ADDRESS_RULE, rules.path(0).path("Name").asString());
		JsonNode rate = rules.path(0).path("Statement").path("RateBasedStatement");
		assertEquals(WebAcl.ADDRESS_RATE_LIMIT, rate.path("Limit").asInt());
		assertEquals("IP", rate.path("AggregateKeyType").asString());
		assertTrue(rate.path("ScopeDownStatement").isMissingNode(), "Matches nothing of the request");
		assertFalse(rules.toString().contains("ByteMatchStatement"), rules.toString());
	}

	@Test
	public void rulesWithinPlan() {
		CloudFormationTemplate template = compile(FrontDoor.PROPERTY_PLAN, "none");
		for (int i = 0; i < 101; i++) {
			WebAcl.of(template).rateLimit("Rule" + i, 10, "POST", List.of("/api/rule" + i));
		}
		IllegalStateException failure = assertThrows(IllegalStateException.class, () -> template.toJson());
		assertTrue(failure.getMessage().contains("allows 100 WAF rules"), failure.getMessage());
	}

	@Test
	public void freePlanByDefault() {
		JsonNode plan = stack(compile(), FrontDoor.EDGE_LAST_STACK).path("Resources").path(FrontDoor.PLAN);
		assertEquals("AWS::PricingPlanManager::Subscription", plan.path("Type").asString());
		JsonNode properties = plan.path("Properties");
		assertEquals("CloudFront", properties.path("PlanFamily").asString());
		assertEquals("FREE", properties.path("PlanTier").asString());
		assertEquals("arn:${AWS::Partition}:cloudfront::${AWS::AccountId}:distribution/${InputMainDistributionId}",
				properties.path("ResourceArns").path(0).path("Fn::Sub").asString());
		assertEquals("InputEdgeFirstWebAclArn", properties.path("ResourceArns").path(1).path("Ref").asString());
	}

	@Test
	public void alarmWhenGrowing() {
		JsonNode last = stack(compile(), FrontDoor.EDGE_LAST_STACK).path("Resources");
		JsonNode alarm = last.path(FrontDoor.REQUESTS_ALARM).path("Properties");
		assertEquals("AWS/CloudFront", alarm.path("Namespace").asString());
		assertEquals("Requests", alarm.path("MetricName").asString());
		assertEquals("InputMainDistributionId", alarm.path("Dimensions").path(0).path("Value").path("Ref").asString());
		assertEquals("Global", alarm.path("Dimensions").path(1).path("Value").asString());
		assertEquals(86400, alarm.path("Period").asInt());
		assertEquals(26667, alarm.path("Threshold").asInt(), "On pace for 80% of 1 million a month");
		assertTrue(alarm.path("AlarmDescription").asString().startsWith("[" + FrontDoor.REQUESTS_ALERT + "]"));
		assertEquals(FrontDoor.ALERTS_TOPIC, alarm.path("AlarmActions").path(0).path("Ref").asString());
		assertEquals("AWS::SNS::Topic", last.path(FrontDoor.ALERTS_TOPIC).path("Type").asString());
	}

	@Test
	public void payAsYouGo() {
		CloudFormationTemplate template = compile(FrontDoor.PROPERTY_PLAN, "none");
		JsonNode last = stack(template, FrontDoor.EDGE_LAST_STACK).path("Resources");
		assertTrue(last.path(FrontDoor.PLAN).isMissingNode(), "No plan");
		assertEquals(266667, last.path(FrontDoor.REQUESTS_ALARM).path("Properties").path("Threshold").asInt(),
				"On pace for 80% of the free 10 million a month");
		assertEquals("AWS::WAFv2::WebACL", stack(template, FrontDoor.EDGE_FIRST_STACK).path("Resources")
				.path(FrontDoor.WEB_ACL).path("Type").asString(), "WAF still on");
	}

	@Test
	public void deployedInOrder() {
		CloudFormationTemplate template = compile();
		template.complete();
		assertEquals(List.of(FrontDoor.EDGE_FIRST_STACK, CloudFormationTemplate.MAIN_STACK, FrontDoor.EDGE_LAST_STACK),
				template.getDeploymentOrder().stream().map(CloudFormationTemplate::getStackKey).toList());
	}

	@Test
	public void namedAfterComponent() {
		assertTrue(json(compile(net.officefloor.cloud.cloudformation.AwsDeployment.PROPERTY_COMPONENT, "orders"))
				.path("Resources").has("FunctionOrders"));
		assertEquals("a-very-long-componen", LambdaDeployment.defaultName("a-very-long-component-name"));
		assertEquals("abc", LambdaDeployment.defaultName("abc-------------------x"));
		assertEquals(LambdaDeployment.DEFAULT_NAME, LambdaDeployment.defaultName(null));
	}

	@Test
	public void apiPathsCannotOverlap() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		FrontDoor.of(template).addApi("One", Map.of("DomainName", "one.example.com"), List.of("/api/*"));
		assertThrows(IllegalStateException.class, () -> FrontDoor.of(template).addApi("Two",
				Map.of("DomainName", "two.example.com"), List.of("/api/*")));
	}

	@Test
	public void nothingPublicWithoutWebhooks() {
		String template = compile().toJson();
		assertFalse(template.contains("\"NONE\""), "No public function URL");
		assertFalse(template.contains("Webhook"), template);
		assertFalse(template.contains(FrontDoor.DOOR_KEY_PARAMETER), template);
		assertFalse(template.contains(FrontDoor.DOOR_HEADER), template);
	}

	@Test
	public void webhooksByTheirOwnDoor() {
		CloudFormationTemplate template = compile(LambdaDeployment.PROPERTY_WEBHOOKS,
				"/api/webhooks/stripe, /api/webhooks/orders");
		FrontDoor.of(template).defaultOrigin("FrontEnd", Map.of("DomainName", "files.example.com"),
				Map.of("ViewerProtocolPolicy", "redirect-to-https"));
		JsonNode json = json(template);
		JsonNode resources = json.path("Resources");

		// Secret the deployer makes, never shown
		JsonNode key = json.path("Parameters").path(FrontDoor.DOOR_KEY_PARAMETER);
		assertTrue(key.path("NoEcho").asBoolean());
		assertTrue(key.path("Default").isMissingNode(), "Never one that is known");
		assertEquals(Set.of(FrontDoor.DOOR_KEY_PARAMETER), template.getGeneratedParameters());
		assertEquals(FrontDoor.DOOR_KEY_PARAMETER, resources.path("FunctionApp").path("Properties")
				.path("Environment").path("Variables").path("OFFICECLOUD_DOOR_KEY").path("Ref").asString());
		String description = resources.path("VersionApp").path("Properties").path("Description").toString();
		assertFalse(description.contains(FrontDoor.DOOR_KEY_PARAMETER), description);
		assertTrue(description.contains(LambdaDeployment.codeKeyParameter("app")), description);
		assertFalse(json.path("Outputs").toString().contains(FrontDoor.DOOR_KEY_PARAMETER));

		// Second function URL, on the same version, called only as a URL
		JsonNode alias = resources.path("WebhookAliasApp").path("Properties");
		assertEquals("VersionApp", alias.path("FunctionVersion").path("Fn::GetAtt").path(0).asString());
		assertEquals("webhook", alias.path("Name").asString());
		assertEquals("NONE", resources.path("WebhookUrlApp").path("Properties").path("AuthType").asString());
		assertEquals("WebhookAliasApp", resources.path("WebhookUrlApp").path("DependsOn").path(0).asString());
		JsonNode url = resources.path("WebhookPermissionUrlApp").path("Properties");
		assertEquals("NONE", url.path("FunctionUrlAuthType").asString());
		JsonNode invoke = resources.path("WebhookPermissionInvokeApp").path("Properties");
		assertEquals("lambda:InvokeFunction", invoke.path("Action").asString());
		assertTrue(invoke.path("InvokedViaFunctionUrl").asBoolean(), "Never by calling the function itself");

		// The first stays as it was, for CloudFront alone
		assertEquals("AWS_IAM", resources.path("UrlApp").path("Properties").path("AuthType").asString());

		// Webhooks before the APIs, as CloudFront takes the first that matches
		JsonNode config = resources.path("Distribution").path("Properties").path("DistributionConfig");
		JsonNode behaviours = config.path("CacheBehaviors");
		assertEquals(3, behaviours.size());
		assertEquals("/api/webhooks/*", behaviours.path(0).path("PathPattern").asString());
		assertEquals("LambdaWebhooksApp", behaviours.path(0).path("TargetOriginId").asString());
		assertEquals("LambdaApp", behaviours.path(2).path("TargetOriginId").asString());

		// Each origin sends the secret of its own door
		Map<String, String> doors = new java.util.HashMap<>();
		config.path("Origins").forEach((origin) -> doors.put(origin.path("Id").asString(),
				origin.path("OriginCustomHeaders").path(0).path("HeaderValue").path("Fn::Sub").asString("")));
		assertEquals(Map.of("FrontEnd", "", "LambdaApp", "signed:${DoorKey}", "LambdaWebhooksApp",
				"webhook:${DoorKey}"), doors);
		config.path("Origins").forEach((origin) -> {
			if (origin.path("Id").asString().equals("LambdaWebhooksApp")) {
				assertTrue(origin.path("OriginAccessControlId").isMissingNode(), "Not signed");
				assertEquals("WebhookUrlApp", origin.path("DomainName").path("Fn::Select").path(1).path("Fn::Split")
						.path(1).path("Fn::GetAtt").path(0).asString());
			}
		});

		// None of it run locally
		assertTrue(template.getNotRunLocally().containsAll(List.of("WebhookAliasApp", "WebhookUrlApp",
				"WebhookPermissionUrlApp", "WebhookPermissionInvokeApp")));
	}

	@Test
	public void webhookWithoutFrontEnd() {
		JsonNode config = json(compile(LambdaDeployment.PROPERTY_WEBHOOKS, "/api/webhooks/stripe")).path("Resources")
				.path("Distribution").path("Properties").path("DistributionConfig");
		assertEquals("LambdaApp", config.path("DefaultCacheBehavior").path("TargetOriginId").asString());
		assertEquals(1, config.path("CacheBehaviors").size());
		assertEquals("LambdaWebhooksApp", config.path("CacheBehaviors").path(0).path("TargetOriginId").asString());
	}

	@Test
	public void noRulesWithoutSchedules() {
		JsonNode resources = json(compile()).path("Resources");
		List<String> rules = new java.util.ArrayList<>();
		resources.properties().forEach((resource) -> {
			if ("AWS::Events::Rule".equals(resource.getValue().path("Type").asString())) {
				rules.add(resource.getKey());
			}
		});
		assertEquals(List.of("KeepApp"), rules);
	}

	@Test
	public void schedules() {
		CloudFormationTemplate template = compile(LambdaDeployment.PROPERTY_SCHEDULES,
				"/api/schedule/reminders every 1 hour, /api/schedule/pay/weekly  every 7 days,"
						+ "/api/schedule/quick every 90 minutes");
		JsonNode resources = json(template).path("Resources");
		Map<String, String> rates = new java.util.TreeMap<>();
		resources.properties().forEach((resource) -> {
			JsonNode rule = resource.getValue().path("Properties");
			JsonNode target = rule.path("Targets").path(0);
			if (!resource.getKey().startsWith("Schedule")) {
				return;
			}
			assertEquals("AWS::Events::Rule", resource.getValue().path("Type").asString());
			assertEquals("AliasApp", target.path("Arn").path("Ref").asString());
			JsonNode input = mapper.readTree(target.path("Input").asString());
			assertEquals(1, input.size());
			rates.put(input.path("officecloudSchedule").asString(), rule.path("ScheduleExpression").asString());

			// Named as the pipeline's role may make, and short enough for AWS
			String name = rule.path("Name").path("Fn::Sub").asString();
			assertTrue(name.matches("\\$\\{AWS::StackName}-app-[0-9a-f]{10}"), name);

			// Only this rule may call it
			JsonNode permission = resources.path("Permission" + resource.getKey()).path("Properties");
			assertEquals("events.amazonaws.com", permission.path("Principal").asString());
			assertEquals("AliasApp", permission.path("FunctionName").path("Ref").asString());
			assertEquals(resource.getKey(), permission.path("SourceArn").path("Fn::GetAtt").path(0).asString());
			assertTrue(template.getNotRunLocally()
					.containsAll(List.of(resource.getKey(), "Permission" + resource.getKey())));
		});
		assertEquals(Map.of("/api/schedule/reminders", "rate(1 hour)", "/api/schedule/pay/weekly", "rate(7 days)",
				"/api/schedule/quick", "rate(90 minutes)"), rates);
	}

	@Test
	public void schedulesNotUnderstood() {
		for (String schedule : new String[] { "/api/reminders every 1 hour", "/api/schedule/reminders",
				"/api/schedule/reminders hourly", "/api/schedule/reminders every 0 hours",
				"/api/schedule/../reminders every 1 hour", "/api/schedule/a every 1 hour,/api/schedule/a every 2 hours" }) {
			assertThrows(Throwable.class, () -> compile(LambdaDeployment.PROPERTY_SCHEDULES, schedule), schedule);
		}
	}
}
