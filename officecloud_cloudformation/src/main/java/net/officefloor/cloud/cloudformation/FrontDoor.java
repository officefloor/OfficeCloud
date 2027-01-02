package net.officefloor.cloud.cloudformation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * The one CloudFront distribution everything deployed together shares, so the
 * front end and the APIs have the same origin, as the session cookie is
 * <code>SameSite=Strict</code>.
 * <p>
 * Each API module, such as <code>officecloud_lambda</code>, adds its origin and
 * the paths it serves. A front end adds the default behaviour. Without a front
 * end, the first API takes every other path.
 * <p>
 * API paths are never cached, and the viewer's headers, including
 * <code>Cookie</code>, <code>Origin</code> and <code>Sec-Fetch-Site</code>, are
 * passed on, except <code>Host</code>.
 * <p>
 * WAF is always on. The rules every component adds to the {@link WebAcl} go on
 * one web ACL. AWS creates a web ACL for CloudFront only in
 * <code>us-east-1</code>, so it is in a related stack deployed first. The
 * pricing plan and the alarm on requests need the distribution, so they are in
 * a related stack deployed last, also in <code>us-east-1</code>, where
 * CloudFront's metrics are.
 *
 * @author Daniel Sagenschneider
 */
public class FrontDoor implements ModelPart {

	/**
	 * Id the part is saved under.
	 */
	public static final String PART_ID = "front-door";

	/**
	 * Logical id of the distribution.
	 */
	public static final String DISTRIBUTION = "Distribution";

	/**
	 * Name of the output giving the address of the deployment.
	 */
	public static final String ADDRESS_OUTPUT = "Address";

	/**
	 * <p>
	 * Parameter giving the application's address, its origin, such as
	 * <code>https://d111111abcdef8.cloudfront.net</code>.
	 * <p>
	 * CloudFront gives the address only once the distribution exists, and the
	 * function cannot take it from the distribution, which depends on the
	 * function. So the deployer gives it, from {@link #ADDRESS_OUTPUT}, updating
	 * the stack once after it is first created.
	 */
	public static final String ORIGIN_PARAMETER = "ApplicationOrigin";

	/**
	 * Address used until the deployer gives the application's own.
	 */
	public static final String UNKNOWN_ORIGIN = "https://localhost";

	/**
	 * Setting of the application's address, given to every function as an
	 * environment variable.
	 */
	public static final String ORIGIN_SETTING = "officecloud.origin";

	/**
	 * Obtains the application's address, from within the template, followed by a
	 * path.
	 *
	 * @param path Path, such as <code>/auth/callback</code>. Empty for the origin.
	 * @return <code>Fn::Sub</code> giving the address.
	 */
	public static Map<String, Object> origin(String path) {
		return CloudFormationTemplate.sub("${" + ORIGIN_PARAMETER + "}" + path);
	}

	/**
	 * Obtains the running application's address, once the deployer has given
	 * it.
	 *
	 * @return Address, or empty if not yet known, such as when not on AWS.
	 */
	public static java.util.Optional<String> runningOrigin() {
		String origin = System.getenv(AwsDeployment.environmentVariable(ORIGIN_SETTING));
		if ((origin == null) || origin.isBlank() || UNKNOWN_ORIGIN.equals(origin)) {
			return java.util.Optional.empty();
		}
		return java.util.Optional.of(origin);
	}

	/**
	 * <p>
	 * Start of the path of every webhook, which another system calls, such as a
	 * payment service.
	 * <p>
	 * CloudFront signs its requests to a function URL, and AWS refuses one with a
	 * body unless the caller sent the body's SHA 256. The application's own front
	 * end does, but no other system knows to. So these paths go to a second
	 * function URL of the same function, which asks for no signature. That URL is
	 * public, so the application refuses all but these paths, and all that did
	 * not come through CloudFront.
	 */
	public static final String WEBHOOK_PATH = "/api/webhooks/";

	/**
	 * Parameter of the secret CloudFront sends the application with each request,
	 * so it knows the request came through CloudFront, and by which door. Only
	 * there once a component has a webhook.
	 */
	public static final String DOOR_KEY_PARAMETER = "DoorKey";

	/**
	 * Setting of the secret, given to every function as an environment variable.
	 */
	public static final String DOOR_KEY_SETTING = "officecloud.door.key";

	/**
	 * Header CloudFront sends the secret in, in place of any the viewer sent.
	 */
	public static final String DOOR_HEADER = "x-officecloud-door";

	/**
	 * Start of {@link #DOOR_HEADER} for the function URL needing CloudFront's
	 * signature, followed by the secret.
	 */
	public static final String SIGNED_DOOR = "signed:";

	/**
	 * Start of {@link #DOOR_HEADER} for the function URL of webhooks, followed by
	 * the secret.
	 */
	public static final String WEBHOOK_DOOR = "webhook:";

	/**
	 * Indicates if the path is of a webhook, and written plainly, so it cannot
	 * lead out to another path once read.
	 *
	 * @param path Path, without its query.
	 * @return <code>true</code> if a webhook's.
	 */
	public static boolean isWebhookPath(String path) {
		return (path != null) && path.startsWith(WEBHOOK_PATH)
				&& path.substring(WEBHOOK_PATH.length()).matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*");
	}

	/**
	 * AWS managed cache policy <code>CachingDisabled</code>.
	 */
	public static final String CACHING_DISABLED = "4135ea2d-6df8-44a3-9df3-4b5a84be39ad";

	/**
	 * AWS managed origin request policy <code>AllViewerExceptHostHeader</code>.
	 */
	public static final String ALL_VIEWER_EXCEPT_HOST_HEADER = "b689b0a8-53d0-40ab-baf2-68738e2966ac";

	/**
	 * Property choosing the CloudFront pricing plan, <code>free</code> or
	 * <code>none</code>.
	 */
	public static final String PROPERTY_PLAN = "officecloud.cloudfront.plan";

	/**
	 * Property giving the application's own domain, such as
	 * <code>bloom-shop.com</code>, in place of the address CloudFront gives.
	 */
	public static final String PROPERTY_DOMAIN = "officecloud.domain";

	/**
	 * Property giving the Route 53 hosted zone of {@link #PROPERTY_DOMAIN}, such
	 * as <code>Z0123456789ABCDEFGHIJ</code>, which its records are kept in.
	 */
	public static final String PROPERTY_HOSTED_ZONE = "officecloud.domain.zone";

	/**
	 * Logical id of the domain's certificate, in {@link #EDGE_FIRST_STACK}, as
	 * CloudFront takes certificates only from <code>us-east-1</code>.
	 */
	public static final String CERTIFICATE = "Certificate";

	/**
	 * Output of {@link #EDGE_FIRST_STACK} giving the certificate's ARN.
	 */
	public static final String CERTIFICATE_ARN_OUTPUT = "CertificateArn";

	/**
	 * Logical ids of the records sending the domain to the distribution.
	 */
	public static final String DOMAIN_RECORD = "DomainRecord";

	public static final String DOMAIN_RECORD_IPV6 = "DomainRecordIpv6";

	/**
	 * Hosted zone of every CloudFront distribution, which an alias record names.
	 */
	public static final String CLOUDFRONT_HOSTED_ZONE = "Z2FDTNDATAQYW2";

	/**
	 * Settings file of the hosting, in the application's
	 * <code>src/main/resources</code>, as {@link ComponentSettings} names it,
	 * keeping the application's own domain with its code.
	 */
	public static final String SETTINGS_FILE = ComponentSettings.file("officecloud", "lambda");

	/**
	 * Setting of {@link #SETTINGS_FILE} giving the application's own domain, as
	 * {@link #PROPERTY_DOMAIN}. Left blank once AWS's own address is chosen.
	 */
	public static final String DOMAIN_SETTING = "domain";

	/**
	 * Setting of {@link #SETTINGS_FILE} giving the domain's hosted zone, as
	 * {@link #PROPERTY_HOSTED_ZONE}.
	 */
	public static final String HOSTED_ZONE_SETTING = "domain.zone";

	/**
	 * Obtains the application's own domain kept with its code, so another
	 * component, such as email, knows its hosted zone is in Route 53.
	 *
	 * @param classLoader {@link ClassLoader} of the application.
	 * @return Domain, if one is kept.
	 */
	public static java.util.Optional<String> keptDomain(ClassLoader classLoader) {
		String domain = ComponentSettings.read(classLoader, SETTINGS_FILE).getOrDefault(DOMAIN_SETTING, "").trim();
		return domain.isEmpty() ? java.util.Optional.empty()
				: java.util.Optional.of(domain.toLowerCase(java.util.Locale.ROOT));
	}

	/**
	 * The application's own domain, with the hosted zone keeping its records.
	 *
	 * @param name       Domain, such as <code>bloom-shop.com</code>.
	 * @param hostedZone Route 53 hosted zone id.
	 */
	public static record Domain(String name, String hostedZone) {

		/**
		 * Obtains the {@link Domain} from its properties.
		 *
		 * @param name       {@link FrontDoor#PROPERTY_DOMAIN}, or blank for none.
		 * @param hostedZone {@link FrontDoor#PROPERTY_HOSTED_ZONE}.
		 * @return {@link Domain}, or <code>null</code> when none is given.
		 * @throws IllegalArgumentException If either is not valid.
		 */
		public static Domain parse(String name, String hostedZone) throws IllegalArgumentException {
			if ((name == null) || name.isBlank()) {
				return null;
			}
			String domain = name.trim().toLowerCase(java.util.Locale.ROOT);
			if (!domain.matches("(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}")) {
				throw new IllegalArgumentException("Property " + PROPERTY_DOMAIN
						+ " must be a domain name, such as bloom-shop.com, without https:// or a path");
			}
			String zone = (hostedZone == null) ? "" : hostedZone.trim().replaceFirst("^/hostedzone/", "");
			if (!zone.matches("Z[A-Z0-9]{1,31}")) {
				throw new IllegalArgumentException("Property " + PROPERTY_HOSTED_ZONE
						+ " must be the Route 53 hosted zone id of " + domain + ", such as Z0123456789ABCDEFGHIJ");
			}
			return new Domain(domain, zone);
		}
	}

	/**
	 * Key of the related stack deployed first, in <code>us-east-1</code>, holding
	 * the web ACL.
	 */
	public static final String EDGE_FIRST_STACK = "EdgeFirst";

	/**
	 * Key of the related stack deployed last, in <code>us-east-1</code>, holding
	 * the pricing plan and the alarm on requests.
	 */
	public static final String EDGE_LAST_STACK = "EdgeLast";

	/**
	 * Logical id of the web ACL.
	 */
	public static final String WEB_ACL = "WebAcl";

	/**
	 * Output of the web ACL's ARN.
	 */
	public static final String WEB_ACL_ARN_OUTPUT = "WebAclArn";

	/**
	 * Output of the distribution's id.
	 */
	public static final String DISTRIBUTION_ID_OUTPUT = "DistributionId";

	/**
	 * Logical id of the CloudFront Function adding the security headers to the
	 * front end's responses. A function, as the Free plan allows only AWS
	 * managed response headers policies, and none carries the content security
	 * policy.
	 */
	public static final String SECURITY_HEADERS = "SecurityHeaders";

	/**
	 * Logical id of the CloudFront Function giving the front end's
	 * <code>index.html</code> for a path that is not a file, such as
	 * <code>/</code> or a page of the front end, as running locally does.
	 */
	public static final String FRONT_END_PAGES = "FrontEndPages";

	/**
	 * Code of {@link #FRONT_END_PAGES}. A path whose last part has no
	 * <code>.</code> is a page, so is given <code>index.html</code>. Others are
	 * files, asked of the front end's bucket as they are.
	 */
	static final String FRONT_END_PAGES_CODE = "function handler(event) {\n" //
			+ "\tvar request = event.request;\n" //
			+ "\tvar last = request.uri.substring(request.uri.lastIndexOf('/') + 1);\n" //
			+ "\tif (last.indexOf('.') < 0) {\n" //
			+ "\t\trequest.uri = '/index.html';\n" //
			+ "\t}\n" //
			+ "\treturn request;\n" //
			+ "}\n";

	/**
	 * AWS managed cache policy <code>CachingOptimized</code>, for a front end's
	 * files.
	 */
	public static final String CACHING_OPTIMIZED = "658327ea-f89d-4fab-a63d-7e88639e58f6";

	/**
	 * Logical id of the pricing plan.
	 */
	public static final String PLAN = "Plan";

	/**
	 * Logical id of the topic the alarms in <code>us-east-1</code> send to.
	 */
	public static final String ALERTS_TOPIC = "AlertsTopic";

	/**
	 * Output of the alerts topic's ARN.
	 */
	public static final String ALERTS_TOPIC_OUTPUT = "AlertsTopicArn";

	/**
	 * Logical id of the alarm on requests.
	 */
	public static final String REQUESTS_ALARM = "AlarmRequests";

	/**
	 * Id of the alert the alarm on requests raises, explained to the owner by
	 * <code>officecloud_watch</code>.
	 */
	public static final String REQUESTS_ALERT = "cloudfront-requests";

	/**
	 * Share of the monthly allowance the alarm on requests warns at.
	 */
	public static final double REQUESTS_ALERT_SHARE = 0.8;

	/**
	 * CloudFront pricing plan.
	 */
	public static enum Plan {

		/**
		 * The flat rate Free plan, the default: $0, including WAF, never charging
		 * more.
		 */
		FREE("free", "FREE", 1_000_000, 5, 5, false,
				"The application is growing. Requests are on pace to pass 80% of the CloudFront Free plan's 1 million a month. Nothing more is charged, but pages may slow if it keeps going over. The next plan is Pro, at $15 a month for 10 million."),

		/**
		 * No plan: pay as you go, inside CloudFront's Always Free allowance, with WAF
		 * charged. A labelled cost: about $5 a month for the web ACL and $1 a month
		 * for each rule.
		 */
		NONE("none", null, 10_000_000, 100, 25, true,
				"The application is growing. Requests are on pace to pass 80% of CloudFront's free 10 million a month. After that, each 10,000 requests costs about 1 cent, and WAF $0.60 a million.");

		private final String property;

		private final String tier;

		private final int monthlyRequests;

		private final int maxRules;

		private final int maxBehaviours;

		private final String requestsAlert;

		/**
		 * Whether WAF rules may match on the request, such as its method and
		 * path. The Free plan has no byte match.
		 */
		private final boolean isMatching;

		private Plan(String property, String tier, int monthlyRequests, int maxRules, int maxBehaviours,
				boolean isMatching, String requestsAlert) {
			this.isMatching = isMatching;
			this.property = property;
			this.tier = tier;
			this.monthlyRequests = monthlyRequests;
			this.maxRules = maxRules;
			this.maxBehaviours = maxBehaviours;
			this.requestsAlert = requestsAlert;
		}

		/**
		 * Obtains the plan from its property value.
		 *
		 * @param value Property value, such as <code>free</code>.
		 * @return {@link Plan}.
		 * @throws IllegalArgumentException If not a plan.
		 */
		public static Plan parse(String value) throws IllegalArgumentException {
			for (Plan plan : values()) {
				if (plan.property.equalsIgnoreCase(value.trim())) {
					return plan;
				}
			}
			throw new IllegalArgumentException("Property " + PROPERTY_PLAN + " must be free or none");
		}

		/**
		 * Obtains the requests a month the plan's allowance covers, for free.
		 *
		 * @return Requests a month.
		 */
		public int getMonthlyRequests() {
			return this.monthlyRequests;
		}

		/**
		 * Obtains the most WAF rules allowed.
		 *
		 * @return Most WAF rules.
		 */
		public int getMaxRules() {
			return this.maxRules;
		}

		/**
		 * Obtains the requests a day the alarm on requests warns above, being on
		 * pace to pass {@link #REQUESTS_ALERT_SHARE} of the month's allowance.
		 *
		 * @return Requests a day.
		 */
		public int getDailyRequestsAlarm() {
			return (int) Math.ceil(this.monthlyRequests * REQUESTS_ALERT_SHARE / 30);
		}
	}

	/**
	 * Obtains the {@link FrontDoor} of the template, adding the distribution.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @return {@link FrontDoor}.
	 */
	public static FrontDoor of(CloudFormationTemplate template) {
		FrontDoor frontDoor = template.part(FrontDoor.class, FrontDoor::new);
		frontDoor.setComponent(template.getComponent());
		template.beforeWrite("front-door", (complete) -> complete.part(FrontDoor.class, FrontDoor::new).write(complete));
		template.parameter(ORIGIN_PARAMETER, "Address of the application, given once CloudFront has given it",
				UNKNOWN_ORIGIN);
		return frontDoor;
	}

	/**
	 * Origin of an API.
	 */
	private static class ApiOrigin {

		private final String id;

		private final Map<String, Object> origin;

		private final List<String> paths;

		private final String component;

		private ApiOrigin(String id, Map<String, Object> origin, List<String> paths, String component) {
			this.id = id;
			this.origin = origin;
			this.paths = paths;
			this.component = component;
		}
	}

	private final List<ApiOrigin> apis = new ArrayList<>();

	/**
	 * Where an application takes its webhooks.
	 */
	private static class WebhookOrigin {

		private final String id;

		private final Map<String, Object> origin;

		private final Map<String, Object> resources;

		private final String component;

		private WebhookOrigin(String id, Map<String, Object> origin, Map<String, Object> resources,
				String component) {
			this.id = id;
			this.origin = origin;
			this.resources = resources;
			this.component = component;
		}
	}

	private final List<WebhookOrigin> webhookOrigins = new ArrayList<>();

	/**
	 * Component of each webhook, by its path.
	 */
	private final Map<String, String> webhooks = new LinkedHashMap<>();

	private Map<String, Object> defaultOrigin = null;

	private Map<String, Object> defaultBehaviour = null;

	private Plan plan = null;

	private Domain domain = null;

	private String defaultId = null;

	private Map<String, Object> defaultOriginGiven = null;

	private Map<String, Object> defaultBehaviourGiven = null;

	/**
	 * Component of the template this was last obtained for, which is adding.
	 */
	private String component = null;

	private synchronized void setComponent(String component) {
		this.component = component;
	}

	private static String describe(String component) {
		return (component != null) ? component : "the application";
	}

	private FrontDoor() {
	}

	/**
	 * Adds an API, such as an application on Lambda.
	 *
	 * @param id     Origin id.
	 * @param origin CloudFront origin, without its <code>Id</code>.
	 * @param paths  Path patterns the API serves, such as <code>/api/*</code>.
	 * @throws IllegalStateException If another API has the id or a path.
	 */
	public synchronized void addApi(String id, Map<String, Object> origin, List<String> paths)
			throws IllegalStateException {
		for (ApiOrigin existing : this.apis) {
			if (existing.id.equals(id)) {
				if (existing.origin.equals(origin) && existing.paths.equals(paths)) {
					return; // same API described again
				}
				throw new IllegalStateException("API " + id + " is described differently");
			}
			for (String path : paths) {
				if (existing.paths.contains(path)) {
					throw new IllegalStateException("Path " + path + " is served by both " + existing.id + " of "
							+ describe(existing.component) + " and " + id + " of " + describe(this.component));
				}
			}
		}
		this.apis.add(new ApiOrigin(id, new LinkedHashMap<>(origin), List.copyOf(paths), this.component));
	}

	/**
	 * Adds a webhook, which another system calls. The component serves the path
	 * as any other, and must itself check who called, such as by the signature a
	 * payment service sends, as anyone may call it.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param path     Path, starting with {@link #WEBHOOK_PATH}, such as
	 *                 <code>/api/webhooks/stripe</code>.
	 * @throws IllegalArgumentException If not the path of a webhook.
	 */
	public static void webhook(CloudFormationTemplate template, String path) throws IllegalArgumentException {
		if (!isWebhookPath(path)) {
			throw new IllegalArgumentException("Webhook path " + path + " must start with " + WEBHOOK_PATH
					+ ", followed by letters, digits, hyphens and underscores, such as " + WEBHOOK_PATH + "stripe");
		}
		FrontDoor frontDoor = of(template);
		template.generatedParameter(DOOR_KEY_PARAMETER,
				"Secret CloudFront sends the application, so it knows a request came through CloudFront");
		synchronized (frontDoor) {
			frontDoor.webhooks.putIfAbsent(path, frontDoor.component);
		}
	}

	/**
	 * Specifies where an application takes its webhooks. Written only if its
	 * component has one, so an application without webhooks has nothing public.
	 *
	 * @param id        Origin id.
	 * @param origin    CloudFront origin, without its <code>Id</code>.
	 * @param resources Resources of the origin, by logical id, each with its
	 *                  <code>Type</code>, <code>DependsOn</code> and
	 *                  <code>Properties</code>.
	 * @throws IllegalStateException If the id is described differently.
	 */
	public synchronized void webhookOrigin(String id, Map<String, Object> origin, Map<String, Object> resources)
			throws IllegalStateException {
		for (WebhookOrigin existing : this.webhookOrigins) {
			if (existing.id.equals(id)) {
				if (existing.origin.equals(origin) && existing.resources.equals(resources)) {
					return; // same described again
				}
				throw new IllegalStateException("Webhooks of " + id + " are described differently");
			}
		}
		this.webhookOrigins.add(new WebhookOrigin(id, new LinkedHashMap<>(origin), new LinkedHashMap<>(resources),
				this.component));
	}

	/**
	 * Obtains where the webhooks go, adding its resources.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @return {@link WebhookOrigin}, or <code>null</code> if no webhooks.
	 */
	@SuppressWarnings("unchecked")
	private WebhookOrigin writeWebhooks(CloudFormationTemplate template) {
		if (this.webhooks.isEmpty()) {
			return null;
		}
		List<String> components = this.webhooks.values().stream().distinct().toList();
		if (components.size() > 1) {
			throw new IllegalStateException("Only one component deployed together may have webhooks, but "
					+ describe(components.get(0)) + " and " + describe(components.get(1)) + " do");
		}
		for (WebhookOrigin door : this.webhookOrigins) {
			if (!java.util.Objects.equals(door.component, components.get(0))) {
				continue;
			}
			for (Map.Entry<String, Object> entry : door.resources.entrySet()) {
				if (template.getResources().containsKey(entry.getKey())) {
					continue; // completed before
				}
				Map<String, Object> described = (Map<String, Object>) entry.getValue();
				CloudFormationTemplate.Resource resource = template.addResource(entry.getKey(),
						(String) described.get("Type"), (Map<String, Object>) described.get("Properties"));
				((List<String>) described.getOrDefault("DependsOn", List.of())).forEach(resource::dependsOn);
				resource.notRunLocally();
			}
			return door;
		}
		throw new IllegalStateException(
				"Nothing of " + describe(components.get(0)) + " takes its webhooks " + this.webhooks.keySet());
	}

	/**
	 * Obtains the origin sending the secret of its door.
	 *
	 * @param id     Origin id.
	 * @param origin Origin, without its <code>Id</code>.
	 * @param door   {@link #SIGNED_DOOR} or {@link #WEBHOOK_DOOR}, or
	 *               <code>null</code> to send none.
	 * @return Origin.
	 */
	private static Map<String, Object> doorOrigin(String id, Map<String, Object> origin, String door) {
		Map<String, Object> written = new LinkedHashMap<>();
		written.put("Id", id);
		written.putAll(origin);
		if (door != null) {
			written.put("OriginCustomHeaders", List.of(Map.of("HeaderName", DOOR_HEADER, "HeaderValue",
					CloudFormationTemplate.sub(door + "${" + DOOR_KEY_PARAMETER + "}"))));
		}
		return written;
	}

	/**
	 * Specifies what serves every path not of an API, such as a front end.
	 *
	 * @param id        Origin id.
	 * @param origin    CloudFront origin, without its <code>Id</code>.
	 * @param behaviour Default cache behaviour, without its
	 *                  <code>TargetOriginId</code>.
	 * @throws IllegalStateException If a different default is already given.
	 */
	public synchronized void defaultOrigin(String id, Map<String, Object> origin, Map<String, Object> behaviour)
			throws IllegalStateException {
		Map<String, Object> withId = new LinkedHashMap<>();
		withId.put("Id", id);
		withId.putAll(origin);
		Map<String, Object> target = new LinkedHashMap<>();
		target.put("TargetOriginId", id);
		target.putAll(behaviour);
		if ((this.defaultOrigin != null) && !(this.defaultOrigin.equals(withId) && this.defaultBehaviour.equals(target))) {
			throw new IllegalStateException("Only one front end may take the paths not of an API");
		}
		this.defaultOrigin = withId;
		this.defaultBehaviour = target;
		this.defaultId = id;
		this.defaultOriginGiven = new LinkedHashMap<>(origin);
		this.defaultBehaviourGiven = new LinkedHashMap<>(behaviour);
	}

	/**
	 * Specifies the CloudFront pricing plan.
	 *
	 * @param plan {@link Plan}.
	 * @throws IllegalStateException If a different plan is already given.
	 */
	public synchronized void plan(Plan plan) throws IllegalStateException {
		if ((this.plan != null) && (this.plan != plan)) {
			throw new IllegalStateException("CloudFront plan is given as both " + this.plan.property + " and "
					+ plan.property);
		}
		this.plan = plan;
	}

	/**
	 * Specifies the application's own domain.
	 *
	 * @param domain {@link Domain}, or <code>null</code> for the address
	 *               CloudFront gives.
	 * @throws IllegalStateException If a different domain is already given.
	 */
	public synchronized void domain(Domain domain) throws IllegalStateException {
		if (domain == null) {
			return;
		}
		if ((this.domain != null) && !this.domain.equals(domain)) {
			throw new IllegalStateException(
					"The domain is given as both " + this.domain.name() + " and " + domain.name());
		}
		this.domain = domain;
	}

	/**
	 * Obtains the application's own domain.
	 *
	 * @return {@link Domain}, or <code>null</code> for the address CloudFront
	 *         gives.
	 */
	public synchronized Domain getDomain() {
		return this.domain;
	}

	/**
	 * Obtains the CloudFront pricing plan.
	 *
	 * @return {@link Plan}, {@link Plan#FREE} if none given.
	 */
	public synchronized Plan getPlan() {
		return (this.plan != null) ? this.plan : Plan.FREE;
	}

	/**
	 * Cache behaviour for an API.
	 *
	 * @param id Origin id.
	 * @return Cache behaviour, without its path.
	 */
	private static Map<String, Object> apiBehaviour(String id) {
		Map<String, Object> behaviour = new LinkedHashMap<>();
		behaviour.put("TargetOriginId", id);
		behaviour.put("ViewerProtocolPolicy", "redirect-to-https");
		behaviour.put("AllowedMethods", List.of("GET", "HEAD", "OPTIONS", "PUT", "PATCH", "POST", "DELETE"));
		behaviour.put("CachedMethods", List.of("GET", "HEAD"));
		behaviour.put("CachePolicyId", CACHING_DISABLED);
		behaviour.put("OriginRequestPolicyId", ALL_VIEWER_EXCEPT_HOST_HEADER);
		behaviour.put("Compress", true);
		return behaviour;
	}

	/**
	 * Writes the distribution into the template.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 */
	private synchronized void write(CloudFormationTemplate template) {
		if (this.apis.isEmpty() && (this.defaultOrigin == null)) {
			return; // nothing behind the front door
		}

		// Origins
		List<Object> origins = new ArrayList<>();
		if (this.defaultOrigin != null) {
			origins.add(this.defaultOrigin);
		}
		WebhookOrigin webhookOrigin = this.writeWebhooks(template);
		for (ApiOrigin api : this.apis) {
			origins.add(doorOrigin(api.id, api.origin, (webhookOrigin != null) ? SIGNED_DOOR : null));
		}
		if (webhookOrigin != null) {
			origins.add(doorOrigin(webhookOrigin.id, webhookOrigin.origin, WEBHOOK_DOOR));
		}

		// Behaviours: without a front end, the first API takes the other paths
		Map<String, Object> defaultBehaviour = (this.defaultBehaviour != null) ? this.defaultBehaviour
				: apiBehaviour(this.apis.get(0).id);

		// A front end's pages carry the content security policy and security headers
		if (this.defaultBehaviour != null) {
			Map<String, Object> function = new LinkedHashMap<>();
			function.put("Name", CloudFormationTemplate.sub("${AWS::StackName}-security"));
			function.put("AutoPublish", true);
			function.put("FunctionConfig", Map.of("Comment", "Content security policy and security headers of the front end",
					"Runtime", "cloudfront-js-2.0"));
			function.put("FunctionCode", securityHeadersCode(ContentSecurityPolicy.of(template).getPolicy()));
			set(template, SECURITY_HEADERS, "AWS::CloudFront::Function", function);

			// Its pages are index.html, as CloudFront asks the bucket only for files
			Map<String, Object> pages = new LinkedHashMap<>();
			pages.put("Name", CloudFormationTemplate.sub("${AWS::StackName}-pages"));
			pages.put("AutoPublish", true);
			pages.put("FunctionConfig",
					Map.of("Comment", "index.html for the front end's pages", "Runtime", "cloudfront-js-2.0"));
			pages.put("FunctionCode", FRONT_END_PAGES_CODE);
			set(template, FRONT_END_PAGES, "AWS::CloudFront::Function", pages);

			defaultBehaviour = new LinkedHashMap<>(defaultBehaviour);
			defaultBehaviour.put("FunctionAssociations",
					List.of(Map.of("EventType", "viewer-request", "FunctionARN",
							CloudFormationTemplate.getAtt(FRONT_END_PAGES, "FunctionARN")),
							Map.of("EventType", "viewer-response", "FunctionARN",
									CloudFormationTemplate.getAtt(SECURITY_HEADERS, "FunctionARN"))));
		}
		List<Object> behaviours = new ArrayList<>();
		if (webhookOrigin != null) {
			// Before the APIs' own, as CloudFront takes the first that matches
			Map<String, Object> behaviour = new LinkedHashMap<>();
			behaviour.put("PathPattern", WEBHOOK_PATH + "*");
			behaviour.putAll(apiBehaviour(webhookOrigin.id));
			behaviours.add(behaviour);
		}
		for (int i = 0; i < this.apis.size(); i++) {
			ApiOrigin api = this.apis.get(i);
			if ((this.defaultBehaviour == null) && (i == 0)) {
				continue; // takes every path already
			}
			for (String path : api.paths) {
				Map<String, Object> behaviour = new LinkedHashMap<>();
				behaviour.put("PathPattern", path);
				behaviour.putAll(apiBehaviour(api.id));
				behaviours.add(behaviour);
			}
		}

		// Within what the plan allows
		Plan plan = this.getPlan();
		WebAcl webAcl = WebAcl.of(template);
		List<Object> rules = plan.isMatching ? webAcl.getRules() : webAcl.getAddressRules();
		if (rules.size() > plan.maxRules) {
			throw new IllegalStateException("The CloudFront " + plan.property + " plan allows " + plan.maxRules
					+ " WAF rules, but the components add " + webAcl.getRuleCount() + ": " + webAcl.describeRules());
		}
		if ((behaviours.size() + 1) > plan.maxBehaviours) {
			throw new IllegalStateException("The CloudFront " + plan.property + " plan allows " + plan.maxBehaviours
					+ " cache behaviours, but there are " + (behaviours.size() + 1));
		}

		// WAF, always on, with its web ACL in us-east-1, deployed first
		CloudFormationTemplate first = template.stack(EDGE_FIRST_STACK, CloudFormationTemplate.US_EAST_1);
		Map<String, Object> acl = new LinkedHashMap<>();
		acl.put("Name", CloudFormationTemplate.sub("${AWS::StackName}"));
		acl.put("Scope", "CLOUDFRONT");
		acl.put("DefaultAction", Map.of("Allow", Map.of()));
		acl.put("VisibilityConfig", WebAcl.visibility(WEB_ACL));
		acl.put("Rules", rules);
		set(first, WEB_ACL, "AWS::WAFv2::WebACL", acl);
		first.output(WEB_ACL_ARN_OUTPUT, CloudFormationTemplate.getAtt(WEB_ACL, "Arn"));

		Map<String, Object> config = new LinkedHashMap<>();
		config.put("Enabled", true);
		config.put("WebACLId", template.input(EDGE_FIRST_STACK, WEB_ACL_ARN_OUTPUT));
		config.put("HttpVersion", "http2and3");
		config.put("IPV6Enabled", true);
		config.put("PriceClass", "PriceClass_All"); // every edge, so users anywhere are served nearby
		config.put("Origins", origins);
		config.put("DefaultCacheBehavior", defaultBehaviour);
		if (!behaviours.isEmpty()) {
			config.put("CacheBehaviors", behaviours);
		}
		// The application's own domain, with its certificate from us-east-1,
		// checked by a record Certificate Manager adds to its hosted zone
		if (this.domain != null) {
			Map<String, Object> certificate = new LinkedHashMap<>();
			certificate.put("DomainName", this.domain.name());
			certificate.put("ValidationMethod", "DNS");
			certificate.put("DomainValidationOptions",
					List.of(Map.of("DomainName", this.domain.name(), "HostedZoneId", this.domain.hostedZone())));
			set(first, CERTIFICATE, "AWS::CertificateManager::Certificate", certificate);
			first.output(CERTIFICATE_ARN_OUTPUT, CloudFormationTemplate.ref(CERTIFICATE));
			config.put("Aliases", List.of(this.domain.name()));
			Map<String, Object> viewer = new LinkedHashMap<>();
			viewer.put("AcmCertificateArn", template.input(EDGE_FIRST_STACK, CERTIFICATE_ARN_OUTPUT));
			viewer.put("SslSupportMethod", "sni-only");
			viewer.put("MinimumProtocolVersion", "TLSv1.2_2021");
			config.put("ViewerCertificate", viewer);
			for (String[] record : new String[][] { { DOMAIN_RECORD, "A" }, { DOMAIN_RECORD_IPV6, "AAAA" } }) {
				Map<String, Object> alias = new LinkedHashMap<>();
				alias.put("HostedZoneId", this.domain.hostedZone());
				alias.put("Name", this.domain.name());
				alias.put("Type", record[1]);
				alias.put("AliasTarget", Map.of("DNSName", CloudFormationTemplate.getAtt(DISTRIBUTION, "DomainName"),
						"HostedZoneId", CLOUDFRONT_HOSTED_ZONE));
				set(template, record[0], "AWS::Route53::RecordSet", alias);
			}
			template.output(ADDRESS_OUTPUT, "https://" + this.domain.name());
		} else {
			template.output(ADDRESS_OUTPUT, CloudFormationTemplate.sub("https://${" + DISTRIBUTION + ".DomainName}"));
		}

		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("DistributionConfig", config);

		set(template, DISTRIBUTION, "AWS::CloudFront::Distribution", properties);
		template.output(DISTRIBUTION_ID_OUTPUT, CloudFormationTemplate.ref(DISTRIBUTION));

		// Plan and alarm need the distribution, so are in us-east-1, deployed last
		CloudFormationTemplate last = template.stack(EDGE_LAST_STACK, CloudFormationTemplate.US_EAST_1);
		Map<String, Object> distributionId = last.input(CloudFormationTemplate.MAIN_STACK, DISTRIBUTION_ID_OUTPUT);
		if (plan.tier != null) {
			Map<String, Object> subscription = new LinkedHashMap<>();
			subscription.put("PlanFamily", "CloudFront");
			subscription.put("PlanTier", plan.tier);
			subscription.put("ResourceArns", List.of(
					CloudFormationTemplate.sub("arn:${AWS::Partition}:cloudfront::${AWS::AccountId}:distribution/${"
							+ distributionId.get("Ref") + "}"),
					last.input(EDGE_FIRST_STACK, WEB_ACL_ARN_OUTPUT)));
			set(last, PLAN, "AWS::PricingPlanManager::Subscription", subscription);
			last.emulatorStandIn("AWS::PricingPlanManager::Subscription", SUBSCRIPTION_STAND_IN);
		}

		// Alarm when on pace to pass most of the month's allowance
		set(last, ALERTS_TOPIC, "AWS::SNS::Topic", Map.of());
		last.output(ALERTS_TOPIC_OUTPUT, CloudFormationTemplate.ref(ALERTS_TOPIC));
		Map<String, Object> alarm = new LinkedHashMap<>();
		alarm.put("AlarmName", CloudFormationTemplate.sub("${AWS::StackName}-" + REQUESTS_ALERT));
		alarm.put("AlarmDescription", "[" + REQUESTS_ALERT + "] " + plan.requestsAlert);
		alarm.put("Namespace", "AWS/CloudFront");
		alarm.put("MetricName", "Requests");
		alarm.put("Dimensions", List.of(Map.of("Name", "DistributionId", "Value", distributionId),
				Map.of("Name", "Region", "Value", "Global")));
		alarm.put("Statistic", "Sum");
		alarm.put("Period", 86400);
		alarm.put("EvaluationPeriods", 1);
		alarm.put("Threshold", plan.getDailyRequestsAlarm());
		alarm.put("ComparisonOperator", "GreaterThanThreshold");
		alarm.put("TreatMissingData", "notBreaching");
		alarm.put("AlarmActions", List.of(CloudFormationTemplate.ref(ALERTS_TOPIC)));
		set(last, REQUESTS_ALARM, "AWS::CloudWatch::Alarm", alarm);
	}

	/**
	 * Obtains the code of the CloudFront Function adding the security headers to
	 * each response of the front end.
	 *
	 * @param contentSecurityPolicy Content security policy, as text or a
	 *                              <code>Fn::Join</code> from
	 *                              {@link ContentSecurityPolicy#getPolicy()}.
	 * @return Code of the function, as text, or a <code>Fn::Join</code> when the
	 *         policy is.
	 */
	@SuppressWarnings("unchecked")
	static Object securityHeadersCode(Object contentSecurityPolicy) {
		String before = "function handler(event) {\n" //
				+ "\tvar headers = event.response.headers;\n" //
				+ "\theaders['content-security-policy'] = { value: '";
		String after = "' };\n" //
				+ "\theaders['strict-transport-security'] = { value: 'max-age=31536000; includeSubDomains' };\n" //
				+ "\theaders['x-content-type-options'] = { value: 'nosniff' };\n" //
				+ "\theaders['x-frame-options'] = { value: 'DENY' };\n" //
				+ "\theaders['referrer-policy'] = { value: 'strict-origin-when-cross-origin' };\n" //
				+ "\treturn event.response;\n" //
				+ "}\n";
		if (contentSecurityPolicy instanceof String text) {
			return before + javaScriptText(text) + after;
		}

		// Values CloudFormation fills in are addresses, so need no escaping
		List<Object> join = (List<Object>) ((Map<String, Object>) contentSecurityPolicy).get("Fn::Join");
		String separator = javaScriptText((String) join.get(0));
		List<Object> parts = new ArrayList<>();
		parts.add(before);
		boolean isFirst = true;
		for (Object part : (List<Object>) join.get(1)) {
			if (!isFirst && !separator.isEmpty()) {
				parts.add(separator);
			}
			isFirst = false;
			parts.add((part instanceof String text) ? javaScriptText(text) : part);
		}
		parts.add(after);
		return Map.of("Fn::Join", List.of("", parts));
	}

	/**
	 * Writes text for inside a JavaScript string in single quotes, so nothing in
	 * it is run as code.
	 *
	 * @param value Text.
	 * @return Text escaped for a JavaScript string.
	 */
	private static String javaScriptText(String value) {
		StringBuilder string = new StringBuilder();
		for (char c : value.toCharArray()) {
			if ((c == '\'') || (c == '\\')) {
				string.append('\\').append(c);
			} else if ((c < 0x20) || (c > 0x7e)) {
				string.append(String.format("\\u%04x", (int) c));
			} else {
				string.append(c);
			}
		}
		return string.toString();
	}

	/**
	 * Sets a resource, as completing may run more than once. Each is hosting,
	 * which a local function URL takes the place of, so is left out when run
	 * locally.
	 *
	 * @param template   {@link CloudFormationTemplate}.
	 * @param logicalId  Logical id.
	 * @param type       Resource type.
	 * @param properties Properties.
	 */
	private static void set(CloudFormationTemplate template, String logicalId, String type,
			Map<String, Object> properties) {
		CloudFormationTemplate.Resource existing = template.getResources().get(logicalId);
		if (existing == null) {
			template.addResource(logicalId, type, properties).notRunLocally();
		} else {
			existing.getProperties().clear();
			existing.getProperties().putAll(properties);
		}
	}

	@Override
	public String getPartId() {
		return PART_ID;
	}

	@Override
	public synchronized Map<String, Object> save() {
		Map<String, Object> saved = new LinkedHashMap<>();
		List<Object> apis = new ArrayList<>();
		for (ApiOrigin api : this.apis) {
			apis.add(Map.of("Id", api.id, "Origin", api.origin, "Paths", api.paths));
		}
		saved.put("Apis", apis);
		if (!this.webhookOrigins.isEmpty()) {
			List<Object> doors = new ArrayList<>();
			for (WebhookOrigin door : this.webhookOrigins) {
				doors.add(Map.of("Id", door.id, "Origin", door.origin, "Resources", door.resources));
			}
			saved.put("WebhookOrigins", doors);
		}
		if (!this.webhooks.isEmpty()) {
			saved.put("Webhooks", List.copyOf(this.webhooks.keySet()));
		}
		if (this.defaultId != null) {
			saved.put("Default", Map.of("Id", this.defaultId, "Origin", this.defaultOriginGiven, "Behaviour",
					this.defaultBehaviourGiven));
		}
		if (this.plan != null) {
			saved.put("Plan", this.plan.property);
		}
		if (this.domain != null) {
			saved.put("Domain", Map.of("Name", this.domain.name(), "HostedZone", this.domain.hostedZone()));
		}
		return saved;
	}

	/**
	 * Loads what was saved, for the component being loaded.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 * @param data     Saved by {@link #save()}.
	 */
	@SuppressWarnings("unchecked")
	static void load(CloudFormationTemplate template, Map<String, Object> data) {
		FrontDoor frontDoor = of(template);
		for (Object item : (List<Object>) data.getOrDefault("Apis", List.of())) {
			Map<String, Object> api = (Map<String, Object>) item;
			frontDoor.addApi((String) api.get("Id"), (Map<String, Object>) api.get("Origin"),
					(List<String>) api.get("Paths"));
		}
		for (Object item : (List<Object>) data.getOrDefault("WebhookOrigins", List.of())) {
			Map<String, Object> door = (Map<String, Object>) item;
			frontDoor.webhookOrigin((String) door.get("Id"), (Map<String, Object>) door.get("Origin"),
					(Map<String, Object>) door.get("Resources"));
		}
		for (Object path : (List<Object>) data.getOrDefault("Webhooks", List.of())) {
			webhook(template, (String) path);
		}
		Map<String, Object> defaultOrigin = (Map<String, Object>) data.get("Default");
		if (defaultOrigin != null) {
			frontDoor.defaultOrigin((String) defaultOrigin.get("Id"), (Map<String, Object>) defaultOrigin.get("Origin"),
					(Map<String, Object>) defaultOrigin.get("Behaviour"));
		}
		Object plan = data.get("Plan");
		if (plan != null) {
			frontDoor.plan(Plan.parse((String) plan));
		}
		Map<String, Object> domain = (Map<String, Object>) data.get("Domain");
		if (domain != null) {
			frontDoor.domain(Domain.parse((String) domain.get("Name"), (String) domain.get("HostedZone")));
		}
	}

	/**
	 * Stands in for the pricing plan in AWS Emulator, which does not have them.
	 */
	private static final EmulatorStandIn SUBSCRIPTION_STAND_IN = new EmulatorStandIn() {

		@Override
		public Map<String, String> create(Map<String, Object> properties, AfterDeploymentContext context) {
			String arn = "arn:aws:pricingplanmanager::000000000000:subscription:officecloud-emulator";
			return Map.of("Ref", arn, "Arn", arn);
		}

		@Override
		public void delete(Map<String, String> created, AfterDeploymentContext context) {
			// Nothing was created
		}
	};

}
