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
 *
 * @author Daniel Sagenschneider
 */
public class FrontDoor {

	/**
	 * Logical id of the distribution.
	 */
	public static final String DISTRIBUTION = "Distribution";

	/**
	 * Name of the output giving the address of the deployment.
	 */
	public static final String ADDRESS_OUTPUT = "Address";

	/**
	 * AWS managed cache policy <code>CachingDisabled</code>.
	 */
	public static final String CACHING_DISABLED = "4135ea2d-6df8-44a3-9df3-4b5a84be39ad";

	/**
	 * AWS managed origin request policy <code>AllViewerExceptHostHeader</code>.
	 */
	public static final String ALL_VIEWER_EXCEPT_HOST_HEADER = "b689b0a8-53d0-40ab-baf2-68738e2966ac";

	/**
	 * Obtains the {@link FrontDoor} of the template, adding the distribution.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @return {@link FrontDoor}.
	 */
	public static FrontDoor of(CloudFormationTemplate template) {
		FrontDoor frontDoor = template.part(FrontDoor.class, FrontDoor::new);
		template.beforeWrite("front-door", (complete) -> complete.part(FrontDoor.class, FrontDoor::new).write(complete));
		template.output(ADDRESS_OUTPUT, CloudFormationTemplate.sub("https://${" + DISTRIBUTION + ".DomainName}"));
		return frontDoor;
	}

	/**
	 * Origin of an API.
	 */
	private static class ApiOrigin {

		private final String id;

		private final Map<String, Object> origin;

		private final List<String> paths;

		private ApiOrigin(String id, Map<String, Object> origin, List<String> paths) {
			this.id = id;
			this.origin = origin;
			this.paths = paths;
		}
	}

	private final List<ApiOrigin> apis = new ArrayList<>();

	private Map<String, Object> defaultOrigin = null;

	private Map<String, Object> defaultBehaviour = null;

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
					throw new IllegalStateException(
							"Path " + path + " is served by both " + existing.id + " and " + id);
				}
			}
		}
		this.apis.add(new ApiOrigin(id, new LinkedHashMap<>(origin), List.copyOf(paths)));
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
		for (ApiOrigin api : this.apis) {
			Map<String, Object> origin = new LinkedHashMap<>();
			origin.put("Id", api.id);
			origin.putAll(api.origin);
			origins.add(origin);
		}

		// Behaviours: without a front end, the first API takes the other paths
		Map<String, Object> defaultBehaviour = (this.defaultBehaviour != null) ? this.defaultBehaviour
				: apiBehaviour(this.apis.get(0).id);
		List<Object> behaviours = new ArrayList<>();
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

		Map<String, Object> config = new LinkedHashMap<>();
		config.put("Enabled", true);
		config.put("HttpVersion", "http2and3");
		config.put("IPV6Enabled", true);
		config.put("PriceClass", "PriceClass_100");
		config.put("Origins", origins);
		config.put("DefaultCacheBehavior", defaultBehaviour);
		if (!behaviours.isEmpty()) {
			config.put("CacheBehaviors", behaviours);
		}
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("DistributionConfig", config);

		// Set rather than add, as completing may run more than once
		CloudFormationTemplate.Resource existing = template.getResources().get(DISTRIBUTION);
		if (existing == null) {
			template.addResource(DISTRIBUTION, "AWS::CloudFront::Distribution", properties);
		} else {
			existing.getProperties().clear();
			existing.getProperties().putAll(properties);
		}
	}

}
