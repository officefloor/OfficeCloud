package net.officefloor.cloud.lambda;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.ComponentSettings;
import net.officefloor.cloud.cloudformation.EmulatorStandIn;
import net.officefloor.cloud.cloudformation.Upload;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.Schedules;
import net.officefloor.cloud.cloudformation.Workloads;
import net.officefloor.frame.api.source.SourceProperties;

/**
 * <p>
 * Describes the application's hosting on Lambda: the function, its role, its
 * log group and its function URL, reached only through the shared CloudFront
 * distribution.
 * <p>
 * The role holds every statement the application's modules declare, and the
 * function receives every setting as an environment variable. Both are filled
 * in when the template is completed, as other modules add to them while
 * compiling.
 * <p>
 * The function URL uses IAM authentication, and only CloudFront may call it,
 * through origin access control, so nothing can skip CloudFront and its WAF
 * rules. Putting the application behind CloudFront turns WAF on.
 *
 * @author Daniel Sagenschneider
 */
public class LambdaDeployment {

	/**
	 * Handler of the function.
	 */
	public static final String HANDLER = OfficeCloudLambda.class.getName() + "::handleRequest";

	/**
	 * Name of the alias that is live, which CloudFront calls.
	 */
	public static final String ALIAS = "live";

	/**
	 * How often the function is called to keep its snapshot.
	 */
	public static final String KEEP_SCHEDULE = "rate(7 days)";

	/**
	 * Runtime of the function.
	 */
	public static final String RUNTIME = "java21";

	/**
	 * Parameter naming the bucket the code is uploaded to.
	 */
	public static final String CODE_BUCKET_PARAMETER = "CodeBucket";

	/**
	 * Property naming the application, for its resources. Several applications
	 * deployed together each need their own. Defaults to the component's name,
	 * cut to fit, or <code>app</code>.
	 */
	public static final String PROPERTY_NAME = "officecloud.lambda.name";

	/**
	 * Default application name.
	 */
	public static final String DEFAULT_NAME = "app";

	/**
	 * Property for the memory of the function, in MB.
	 */
	public static final String PROPERTY_MEMORY = "officecloud.lambda.memory";

	/**
	 * Default memory. The free allowance is 400,000 GB seconds a month, so 800,000
	 * seconds of running at this size.
	 */
	public static final int DEFAULT_MEMORY = 512;

	/**
	 * Property for the longest time a request may take, in seconds.
	 */
	public static final String PROPERTY_TIMEOUT = "officecloud.lambda.timeout";

	/**
	 * Default timeout, matching how long CloudFront waits for its origin.
	 */
	public static final int DEFAULT_TIMEOUT = 30;

	/**
	 * Property for the architecture, <code>arm64</code> or <code>x86_64</code>.
	 */
	public static final String PROPERTY_ARCHITECTURE = "officecloud.lambda.architecture";

	/**
	 * Default architecture. It costs less than <code>x86_64</code> once beyond
	 * the free allowance.
	 */
	public static final String DEFAULT_ARCHITECTURE = "arm64";

	/**
	 * Property for the days logs are kept.
	 */
	public static final String PROPERTY_LOG_RETENTION_DAYS = "officecloud.lambda.log.retention.days";

	/**
	 * Default days logs are kept.
	 */
	public static final int DEFAULT_LOG_RETENTION_DAYS = 30;

	/**
	 * Property for the most requests run at once. Empty for no limit of its own.
	 * New accounts may have too little concurrency to set this.
	 */
	public static final String PROPERTY_CONCURRENCY = "officecloud.lambda.concurrency";

	/**
	 * Property for the paths the application serves behind a front end, comma
	 * separated. Without a front end, it serves every path.
	 */
	public static final String PROPERTY_PATHS = "officecloud.lambda.paths";

	/**
	 * Default paths served behind a front end.
	 */
	public static final String DEFAULT_PATHS = "/auth/*,/api/*";

	/**
	 * Property for the paths of the application's own webhooks, comma separated,
	 * such as <code>/api/webhooks/orders</code>. A component adds its own with
	 * {@link FrontDoor#webhook(CloudFormationTemplate, String)}.
	 */
	public static final String PROPERTY_WEBHOOKS = "officecloud.lambda.webhooks";

	/**
	 * Property for the application's own work on a schedule, comma separated, each
	 * a path and how often it is called, such as
	 * <code>/api/schedule/reminders every 1 hour</code>. In minutes, hours or days.
	 * A component adds its own with
	 * {@link Schedules#every(CloudFormationTemplate, String, Duration)}.
	 */
	public static final String PROPERTY_SCHEDULES = "officecloud.lambda.schedules";

	/**
	 * Name of the alias webhooks are sent to, on the same version as
	 * {@link #ALIAS}, as a function URL is for one alias.
	 */
	public static final String WEBHOOK_ALIAS = "webhook";

	/**
	 * Options for the JVM, to start faster, as AWS suggests for Lambda.
	 */
	public static final String JAVA_TOOL_OPTIONS = "-XX:+TieredCompilation -XX:TieredStopAtLevel=1";

	/**
	 * Configuration read from properties.
	 */
	static class Configuration {

		private static final Pattern SCHEDULE = Pattern
				.compile("(\\S+)\\s+every\\s+([1-9][0-9]{0,5})\\s+(minute|hour|day)s?");

		final String name;

		final int memory;

		final int timeout;

		final String architecture;

		final int logRetentionDays;

		final Integer concurrency;

		final List<String> paths;

		final List<String> webhooks;

		final Map<String, Duration> schedules;

		final FrontDoor.Plan plan;

		final FrontDoor.Domain domain;

		Configuration(SourceProperties properties) {
			this(properties, Map.of());
		}

		/**
		 * Instantiate.
		 *
		 * @param properties {@link SourceProperties}.
		 * @param settings   Settings of its own file, {@link #SETTINGS_FILE}, such
		 *                   as the application's domain, which a property
		 *                   overrides.
		 */
		Configuration(SourceProperties properties, Map<String, String> settings) {
			this.plan = FrontDoor.Plan.parse(properties.getProperty(FrontDoor.PROPERTY_PLAN, "free"));
			this.domain = FrontDoor.Domain.parse(
					properties.getProperty(FrontDoor.PROPERTY_DOMAIN, settings.getOrDefault(DOMAIN_SETTING, "")),
					properties.getProperty(FrontDoor.PROPERTY_HOSTED_ZONE,
							settings.getOrDefault(HOSTED_ZONE_SETTING, "")));
			this.name = properties.getProperty(PROPERTY_NAME,
					defaultName(properties.getProperty(AwsDeployment.PROPERTY_COMPONENT, null))).trim();
			if (!this.name.matches("[a-z][a-z0-9-]{0,19}")) {
				throw new IllegalArgumentException("Property " + PROPERTY_NAME
						+ " must be lower case letters, digits and hyphens, starting with a letter, at most 20");
			}
			this.memory = number(properties, PROPERTY_MEMORY, DEFAULT_MEMORY, 128, 10240);
			this.timeout = number(properties, PROPERTY_TIMEOUT, DEFAULT_TIMEOUT, 1, 900);
			this.architecture = properties.getProperty(PROPERTY_ARCHITECTURE, DEFAULT_ARCHITECTURE).trim();
			if (!List.of("arm64", "x86_64").contains(this.architecture)) {
				throw new IllegalArgumentException("Property " + PROPERTY_ARCHITECTURE + " must be arm64 or x86_64");
			}
			this.logRetentionDays = number(properties, PROPERTY_LOG_RETENTION_DAYS, DEFAULT_LOG_RETENTION_DAYS, 1,
					3653);
			String concurrency = properties.getProperty(PROPERTY_CONCURRENCY, "").trim();
			this.concurrency = concurrency.isEmpty() ? null
					: number(properties, PROPERTY_CONCURRENCY, 0, 1, Integer.MAX_VALUE);
			List<String> paths = new ArrayList<>();
			for (String path : properties.getProperty(PROPERTY_PATHS, DEFAULT_PATHS).split(",")) {
				path = path.trim();
				if (path.isEmpty()) {
					continue;
				}
				if (!path.startsWith("/")) {
					throw new IllegalArgumentException("Property " + PROPERTY_PATHS + " paths must start with /");
				}
				paths.add(path);
			}
			if (paths.isEmpty()) {
				throw new IllegalArgumentException("Property " + PROPERTY_PATHS + " must give at least one path");
			}
			this.paths = List.copyOf(paths);
			List<String> webhooks = new ArrayList<>();
			for (String path : properties.getProperty(PROPERTY_WEBHOOKS, "").split(",")) {
				path = path.trim();
				if (path.isEmpty()) {
					continue;
				}
				if (!FrontDoor.isWebhookPath(path)) {
					throw new IllegalArgumentException("Property " + PROPERTY_WEBHOOKS + " paths must start with "
							+ FrontDoor.WEBHOOK_PATH + ", such as " + FrontDoor.WEBHOOK_PATH + "orders");
				}
				webhooks.add(path);
			}
			this.webhooks = List.copyOf(webhooks);
			Map<String, Duration> schedules = new LinkedHashMap<>();
			for (String schedule : properties.getProperty(PROPERTY_SCHEDULES, "").split(",")) {
				schedule = schedule.trim();
				if (schedule.isEmpty()) {
					continue;
				}
				Matcher matcher = SCHEDULE.matcher(schedule);
				if (!matcher.matches() || !Schedules.isSchedulePath(matcher.group(1))
						|| (schedules.put(matcher.group(1),
								Duration.of(Long.parseLong(matcher.group(2)),
										ChronoUnit.valueOf(matcher.group(3).toUpperCase(Locale.ROOT) + "S"))) != null)) {
					throw new IllegalArgumentException("Property " + PROPERTY_SCHEDULES + " must give each path once,"
							+ " starting with " + Schedules.PATH + ", and how often in minutes, hours or days, such as "
							+ Schedules.PATH + "reminders every 1 hour");
				}
			}
			this.schedules = schedules;
		}

		private static int number(SourceProperties properties, String name, int defaultValue, int min, int max) {
			String value = properties.getProperty(name, String.valueOf(defaultValue)).trim();
			int number;
			try {
				number = Integer.parseInt(value);
			} catch (NumberFormatException ex) {
				number = min - 1;
			}
			if ((number < min) || (number > max)) {
				throw new IllegalArgumentException(
						"Property " + name + " must be a whole number from " + min + " to " + max);
			}
			return number;
		}
	}

	/**
	 * Obtains the default application name from the component's name, cut to the
	 * 20 characters allowed.
	 *
	 * @param component Component's name, or <code>null</code>.
	 * @return Application name.
	 */
	static String defaultName(String component) {
		if ((component == null) || component.isBlank()) {
			return DEFAULT_NAME;
		}
		String name = component.trim();
		if (name.length() > 20) {
			name = name.substring(0, 20);
		}
		return name.replaceAll("-+$", "");
	}

	/**
	 * Obtains the parameter naming the uploaded code of an application.
	 *
	 * @param name Application name.
	 * @return Parameter name.
	 */
	public static String codeKeyParameter(String name) {
		return CloudFormationTemplate.logicalId("CodeKey", name);
	}

	/**
	 * Obtains the logical id of the function.
	 *
	 * @param name Application name.
	 * @return Logical id.
	 */
	public static String functionId(String name) {
		return CloudFormationTemplate.logicalId("Function", name);
	}

	/**
	 * Obtains the logical id of the function's role.
	 *
	 * @param name Application name.
	 * @return Logical id.
	 */
	public static String roleId(String name) {
		return CloudFormationTemplate.logicalId("Role", name);
	}

	/**
	 * Obtains the logical id of the function's log group.
	 *
	 * @param name Application name.
	 * @return Logical id.
	 */
	public static String logGroupId(String name) {
		return CloudFormationTemplate.logicalId("LogGroup", name);
	}

	/**
	 * Describes the hosting of the application, if compiling for a deployment.
	 *
	 * @param properties {@link SourceProperties} of the OfficeFloor.
	 */
	static void describe(SourceProperties properties) {
		AwsDeployment.getCurrent().ifPresent((deployment) -> describe(deployment.getTemplate(),
				new Configuration(properties)));
	}

	/**
	 * Describes the hosting of the application, if compiling for a deployment,
	 * with the settings of its own file.
	 *
	 * @param properties {@link net.officefloor.frame.api.source.SourceContext}
	 *                   of the OfficeFloor.
	 */
	static void describe(net.officefloor.frame.api.source.SourceContext properties) {
		AwsDeployment.getCurrent().ifPresent((deployment) -> describe(deployment.getTemplate(), new Configuration(
				properties, ComponentSettings.read(properties.getClassLoader(), SETTINGS_FILE))));
	}

	/**
	 * Settings file of the hosting, {@link FrontDoor#SETTINGS_FILE}.
	 */
	public static final String SETTINGS_FILE = FrontDoor.SETTINGS_FILE;

	/**
	 * {@link FrontDoor#DOMAIN_SETTING}.
	 */
	public static final String DOMAIN_SETTING = FrontDoor.DOMAIN_SETTING;

	/**
	 * {@link FrontDoor#HOSTED_ZONE_SETTING}.
	 */
	public static final String HOSTED_ZONE_SETTING = FrontDoor.HOSTED_ZONE_SETTING;

	/**
	 * Describes the hosting of the application.
	 *
	 * @param template      {@link CloudFormationTemplate}.
	 * @param configuration {@link Configuration}.
	 */
	static void describe(CloudFormationTemplate template, Configuration configuration) {
		String name = configuration.name;
		String functionId = functionId(name);
		String roleId = roleId(name);
		String logGroupId = logGroupId(name);
		String versionId = CloudFormationTemplate.logicalId("Version", name);
		String aliasId = CloudFormationTemplate.logicalId("Alias", name);
		String keepId = CloudFormationTemplate.logicalId("Keep", name);
		String keepPermissionId = CloudFormationTemplate.logicalId("PermissionKeep", name);
		String urlId = CloudFormationTemplate.logicalId("Url", name);
		String accessId = CloudFormationTemplate.logicalId("OriginAccess", name);
		String resourceName = "${AWS::StackName}-" + name;

		// Where the deployer uploaded the code
		template.parameter(CODE_BUCKET_PARAMETER, "Bucket the code is uploaded to");
		template.parameter(codeKeyParameter(name), "Key of the uploaded code of " + name);
		template.upload(Upload.LAMBDA_CODE, Map.of(Upload.PARAMETER, codeKeyParameter(name)));

		// Logs, kept for a limited time
		Map<String, Object> logGroup = new LinkedHashMap<>();
		logGroup.put("LogGroupName", CloudFormationTemplate.sub("/aws/lambda/" + resourceName));
		logGroup.put("RetentionInDays", configuration.logRetentionDays);
		template.addResource(logGroupId, "AWS::Logs::LogGroup", logGroup);

		// Role, writing only to its own logs, with the modules' statements added
		// when completed
		Map<String, Object> role = new LinkedHashMap<>();
		role.put("AssumeRolePolicyDocument", Map.of("Version", "2012-10-17", "Statement",
				List.of(Map.of("Effect", "Allow", "Principal", Map.of("Service", "lambda.amazonaws.com"), "Action",
						"sts:AssumeRole"))));
		role.put("Policies", List.of(logsPolicy(logGroupId)));
		template.addResource(roleId, "AWS::IAM::Role", role);

		// Function, with the settings added when completed
		Map<String, Object> function = new LinkedHashMap<>();
		function.put("FunctionName", CloudFormationTemplate.sub(resourceName));
		function.put("Runtime", RUNTIME);
		function.put("Handler", HANDLER);
		function.put("Architectures", List.of(configuration.architecture));
		function.put("MemorySize", configuration.memory);
		function.put("Timeout", configuration.timeout);
		function.put("Role", CloudFormationTemplate.getAtt(roleId, "Arn"));
		function.put("Code", Map.of("S3Bucket", CloudFormationTemplate.ref(CODE_BUCKET_PARAMETER), "S3Key",
				CloudFormationTemplate.ref(codeKeyParameter(name))));
		function.put("LoggingConfig", Map.of("LogGroup", CloudFormationTemplate.ref(logGroupId)));
		function.put("Environment", Map.of("Variables", Map.of("JAVA_TOOL_OPTIONS", JAVA_TOOL_OPTIONS)));
		if (configuration.concurrency != null) {
			function.put("ReservedConcurrentExecutions", configuration.concurrency);
		}
		// Resumed from a snapshot taken once OfficeFloor is open, so the first
		// request is quick. Only a published version has one.
		function.put("SnapStart", Map.of("ApplyOn", "PublishedVersions"));
		// The function, its URL and what CloudFront needs of it run locally by
		// other means, a JVM behind a local function URL, so are left out there.
		// Its log group and role are deployed, as the function uses them.
		template.addResource(functionId, "AWS::Lambda::Function", function).dependsOn(logGroupId).notRunLocally();

		// Version published, with its snapshot, whenever the code or settings
		// change, as its description is given both when completed
		Map<String, Object> version = new LinkedHashMap<>();
		version.put("FunctionName", CloudFormationTemplate.ref(functionId));
		template.addResource(versionId, "AWS::Lambda::Version", version).notRunLocally();

		// Alias that is live, moved to each version once published
		Map<String, Object> alias = new LinkedHashMap<>();
		alias.put("FunctionName", CloudFormationTemplate.ref(functionId));
		alias.put("FunctionVersion", CloudFormationTemplate.getAtt(versionId, "Version"));
		alias.put("Name", ALIAS);
		template.addResource(aliasId, "AWS::Lambda::Alias", alias).notRunLocally();

		// Called each week, so Lambda keeps the snapshot, which it deletes after
		// 14 days without a request. Scheduled rules are free.
		Map<String, Object> keep = new LinkedHashMap<>();
		keep.put("Name", CloudFormationTemplate.sub(resourceName + "-keep"));
		keep.put("Description", "Keeps the function's snapshot, which Lambda deletes after 14 days unused");
		keep.put("ScheduleExpression", KEEP_SCHEDULE);
		keep.put("State", "ENABLED");
		keep.put("Targets", List.of(Map.of("Id", "function", "Arn", CloudFormationTemplate.ref(aliasId))));
		template.addResource(keepId, "AWS::Events::Rule", keep).notRunLocally();
		Map<String, Object> keepPermission = new LinkedHashMap<>();
		keepPermission.put("FunctionName", CloudFormationTemplate.ref(aliasId));
		keepPermission.put("Action", "lambda:InvokeFunction");
		keepPermission.put("Principal", "events.amazonaws.com");
		keepPermission.put("SourceArn", CloudFormationTemplate.getAtt(keepId, "Arn"));
		template.addResource(keepPermissionId, "AWS::Lambda::Permission", keepPermission).notRunLocally();

		// Function URL, only for CloudFront
		Map<String, Object> url = new LinkedHashMap<>();
		url.put("TargetFunctionArn", CloudFormationTemplate.getAtt(functionId, "Arn"));
		url.put("Qualifier", ALIAS);
		url.put("AuthType", "AWS_IAM");
		url.put("InvokeMode", "BUFFERED");
		template.addResource(urlId, "AWS::Lambda::Url", url).dependsOn(aliasId).notRunLocally();
		Object distributionArn = CloudFormationTemplate.sub(
				"arn:${AWS::Partition}:cloudfront::${AWS::AccountId}:distribution/${" + FrontDoor.DISTRIBUTION + "}");
		for (String action : new String[] { "lambda:InvokeFunctionUrl", "lambda:InvokeFunction" }) {
			Map<String, Object> permission = new LinkedHashMap<>();
			permission.put("FunctionName", CloudFormationTemplate.ref(aliasId)); // the alias's ARN
			permission.put("Action", action);
			permission.put("Principal", "cloudfront.amazonaws.com");
			permission.put("SourceArn", distributionArn);
			if (action.equals("lambda:InvokeFunctionUrl")) {
				permission.put("FunctionUrlAuthType", "AWS_IAM");
			}
			template.addResource(CloudFormationTemplate.logicalId(
					action.endsWith("Url") ? "PermissionUrl" : "PermissionInvoke", name), "AWS::Lambda::Permission",
					permission).notRunLocally();
		}

		// CloudFront signs its requests to the function URL
		Map<String, Object> access = new LinkedHashMap<>();
		access.put("OriginAccessControlConfig",
				Map.of("Name", CloudFormationTemplate.sub(resourceName), "OriginAccessControlOriginType", "lambda",
						"SigningBehavior", "always", "SigningProtocol", "sigv4"));
		template.addResource(accessId, "AWS::CloudFront::OriginAccessControl", access).notRunLocally();

		// Origin on the shared distribution
		Map<String, Object> origin = new LinkedHashMap<>();
		origin.put("DomainName", Map.of("Fn::Select",
				List.of(2, Map.of("Fn::Split", List.of("/", CloudFormationTemplate.getAtt(urlId, "FunctionUrl"))))));
		origin.put("OriginAccessControlId", CloudFormationTemplate.getAtt(accessId, "Id"));
		origin.put("CustomOriginConfig", Map.of("OriginProtocolPolicy", "https-only", "OriginSSLProtocols",
				List.of("TLSv1.2"), "OriginReadTimeout", Math.min(configuration.timeout, 60)));
		FrontDoor frontDoor = FrontDoor.of(template);
		frontDoor.addApi(CloudFormationTemplate.logicalId("Lambda", name), origin, configuration.paths);

		// Second function URL, added only if there are webhooks
		describeWebhooks(frontDoor, name, functionId, versionId, configuration);
		for (String path : configuration.webhooks) {
			FrontDoor.webhook(template, path);
		}

		// Called by a rule each, when there is work on a schedule
		Schedules.of(template).target(template.getComponent(), aliasId, resourceName);
		configuration.schedules.forEach((path, interval) -> Schedules.every(template, path, interval));

		// Behind WAF, on the chosen plan
		frontDoor.plan(configuration.plan);

		// At the application's own domain, when it has one
		frontDoor.domain(configuration.domain);

		// Role and settings completed once every module has described itself
		Workloads.of(template).lambda(template.getComponent(), roleId, List.of(logsPolicy(logGroupId)), functionId,
				Map.of("JAVA_TOOL_OPTIONS", JAVA_TOOL_OPTIONS));

		// AWS Emulator does not run Java functions, so they run in Docker instead
		template.emulatorStandIn("AWS::Lambda::Function", FUNCTION_STAND_IN);
		template.emulatorStandIn("AWS::Lambda::Version", VERSION_STAND_IN);
		template.emulatorStandIn("AWS::Lambda::Alias", ALIAS_STAND_IN);
		template.emulatorStandIn("AWS::Lambda::Url", URL_STAND_IN);
		template.emulatorStandIn("AWS::Lambda::Permission", PERMISSION_STAND_IN);
		template.emulatorStandIn("AWS::Events::Rule", RULE_STAND_IN);
	}

	/**
	 * Describes where the application takes its webhooks: a second function URL,
	 * of another alias of the same version, asking for no signature. Anyone may
	 * call it, so {@link OfficeCloudLambda} refuses what did not come through
	 * CloudFront, and any path not of a webhook.
	 *
	 * @param frontDoor     {@link FrontDoor}.
	 * @param name          Application name.
	 * @param functionId    Logical id of the function.
	 * @param versionId     Logical id of its version.
	 * @param configuration {@link Configuration}.
	 */
	private static void describeWebhooks(FrontDoor frontDoor, String name, String functionId, String versionId,
			Configuration configuration) {
		String aliasId = CloudFormationTemplate.logicalId("WebhookAlias", name);
		String urlId = CloudFormationTemplate.logicalId("WebhookUrl", name);
		Map<String, Object> resources = new LinkedHashMap<>();
		resources.put(aliasId, Map.of("Type", "AWS::Lambda::Alias", "Properties",
				Map.of("FunctionName", CloudFormationTemplate.ref(functionId), "FunctionVersion",
						CloudFormationTemplate.getAtt(versionId, "Version"), "Name", WEBHOOK_ALIAS)));
		resources.put(urlId, Map.of("Type", "AWS::Lambda::Url", "DependsOn", List.of(aliasId), "Properties",
				Map.of("TargetFunctionArn", CloudFormationTemplate.getAtt(functionId, "Arn"), "Qualifier",
						WEBHOOK_ALIAS, "AuthType", "NONE", "InvokeMode", "BUFFERED")));
		resources.put(CloudFormationTemplate.logicalId("WebhookPermissionUrl", name),
				Map.of("Type", "AWS::Lambda::Permission", "Properties",
						Map.of("FunctionName", CloudFormationTemplate.ref(aliasId), "Action",
								"lambda:InvokeFunctionUrl", "Principal", "*", "FunctionUrlAuthType", "NONE")));
		// Only through its URL, never by calling the function itself
		resources.put(CloudFormationTemplate.logicalId("WebhookPermissionInvoke", name),
				Map.of("Type", "AWS::Lambda::Permission", "Properties",
						Map.of("FunctionName", CloudFormationTemplate.ref(aliasId), "Action", "lambda:InvokeFunction",
								"Principal", "*", "InvokedViaFunctionUrl", true)));
		Map<String, Object> origin = new LinkedHashMap<>();
		origin.put("DomainName", Map.of("Fn::Select",
				List.of(2, Map.of("Fn::Split", List.of("/", CloudFormationTemplate.getAtt(urlId, "FunctionUrl"))))));
		origin.put("CustomOriginConfig", Map.of("OriginProtocolPolicy", "https-only", "OriginSSLProtocols",
				List.of("TLSv1.2"), "OriginReadTimeout", Math.min(configuration.timeout, 60)));
		frontDoor.webhookOrigin(CloudFormationTemplate.logicalId("LambdaWebhooks", name), origin, resources);
	}

	/**
	 * Policy writing only to the function's own logs.
	 *
	 * @param logGroupId Logical id of the log group.
	 * @return Policy.
	 */
	private static Map<String, Object> logsPolicy(String logGroupId) {
		return Map.of("PolicyName", "logs", "PolicyDocument",
				Map.of("Version", "2012-10-17", "Statement",
						List.of(Map.of("Effect", "Allow", "Action", List.of("logs:CreateLogStream", "logs:PutLogEvents"),
								"Resource", CloudFormationTemplate.getAtt(logGroupId, "Arn")))));
	}

	/**
	 * Stands in for a function in AWS Emulator, where it is run in Docker by the
	 * tests instead.
	 */
	private static final EmulatorStandIn FUNCTION_STAND_IN = new EmulatorStandIn() {

		@Override
		public Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context) {
			String name = "officecloud-emulator-function";
			return Map.of("Ref", name, "Arn", "arn:aws:lambda:us-east-1:000000000000:function:" + name);
		}

		@Override
		public void delete(Map<String, String> created, AfterDeploymentContext context) {
			// Nothing was created
		}
	};

	/**
	 * Stands in for a function URL in AWS Emulator, which does not create them.
	 */
	private static final EmulatorStandIn URL_STAND_IN = new EmulatorStandIn() {

		@Override
		public Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context) {
			return Map.of("Ref", "arn:aws:lambda:us-east-1:000000000000:function:officecloud-emulator-function",
					"FunctionArn", "arn:aws:lambda:us-east-1:000000000000:function:officecloud-emulator-function",
					"FunctionUrl", "https://officecloud-emulator.lambda-url.us-east-1.on.aws/");
		}

		@Override
		public void delete(Map<String, String> created, AfterDeploymentContext context) {
			// Nothing was created
		}
	};

	/**
	 * Stands in for a function's version in AWS Emulator.
	 */
	private static final EmulatorStandIn VERSION_STAND_IN = new EmulatorStandIn() {

		@Override
		public Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context) {
			return Map.of("Ref", "arn:aws:lambda:us-east-1:000000000000:function:officecloud-emulator-function:1",
					"Version", "1");
		}

		@Override
		public void delete(Map<String, String> created, AfterDeploymentContext context) {
			// Nothing was created
		}
	};

	/**
	 * Stands in for a function's alias in AWS Emulator.
	 */
	private static final EmulatorStandIn ALIAS_STAND_IN = new EmulatorStandIn() {

		@Override
		public Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context) {
			return Map.of("Ref", "arn:aws:lambda:us-east-1:000000000000:function:officecloud-emulator-function:" + ALIAS);
		}

		@Override
		public void delete(Map<String, String> created, AfterDeploymentContext context) {
			// Nothing was created
		}
	};

	/**
	 * Stands in for the schedule keeping the snapshot in AWS Emulator.
	 */
	private static final EmulatorStandIn RULE_STAND_IN = new EmulatorStandIn() {

		@Override
		public Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context) {
			return Map.of("Ref", "officecloud-emulator-keep", "Arn",
					"arn:aws:events:us-east-1:000000000000:rule/officecloud-emulator-keep");
		}

		@Override
		public void delete(Map<String, String> created, AfterDeploymentContext context) {
			// Nothing was created
		}
	};

	/**
	 * Stands in for a permission on a function in AWS Emulator.
	 */
	private static final EmulatorStandIn PERMISSION_STAND_IN = new EmulatorStandIn() {

		@Override
		public Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context) {
			return Map.of("Ref", "officecloud-emulator-permission");
		}

		@Override
		public void delete(Map<String, String> created, AfterDeploymentContext context) {
			// Nothing was created
		}
	};

	private LambdaDeployment() {
	}

}
