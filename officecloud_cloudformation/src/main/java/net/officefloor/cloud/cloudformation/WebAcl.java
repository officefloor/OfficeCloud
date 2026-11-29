package net.officefloor.cloud.cloudformation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * The WAF rules every component adds for what it serves, such as sign in
 * limiting how often one address may try a password.
 * <p>
 * The rules go on the one web ACL of the shared CloudFront distribution, which
 * {@link FrontDoor} creates when a hosting module, such as
 * <code>officecloud_lambda</code>, puts an application behind it. So WAF is
 * always on in a deployment to AWS, and the rules are the same whichever
 * hosting is used.
 *
 * @author Daniel Sagenschneider
 */
public class WebAcl {

	/**
	 * Lowest limit WAF allows for a rate rule.
	 */
	public static final int MINIMUM_RATE_LIMIT = 10;

	/**
	 * Seconds over which a rate rule counts requests from one address.
	 */
	public static final int RATE_WINDOW_SECONDS = 300;

	/**
	 * Obtains the {@link WebAcl} of the template.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 * @return {@link WebAcl}.
	 */
	public static WebAcl of(CloudFormationTemplate template) {
		return template.part(WebAcl.class, WebAcl::new);
	}

	/**
	 * Rules by name, in the order added.
	 */
	private final Map<String, Map<String, Object>> rules = new LinkedHashMap<>();

	private WebAcl() {
	}

	/**
	 * Adds a rule blocking an address that sends more than a limit of matching
	 * requests over {@link #RATE_WINDOW_SECONDS}.
	 *
	 * @param name   Name of the rule, letters and digits, such as
	 *               <code>SignIn</code>.
	 * @param limit  Most matching requests from one address over the window.
	 * @param method HTTP method the requests use, such as <code>POST</code>.
	 * @param paths  Exact paths of the requests, such as
	 *               <code>/auth/login</code>.
	 * @throws IllegalArgumentException If the rule is not valid.
	 * @throws IllegalStateException    If a different rule has the name.
	 */
	public synchronized void rateLimit(String name, int limit, String method, List<String> paths)
			throws IllegalArgumentException, IllegalStateException {
		if (!name.matches("[A-Za-z][A-Za-z0-9]{0,63}")) {
			throw new IllegalArgumentException("WAF rule name must be letters and digits, starting with a letter");
		}
		if (limit < MINIMUM_RATE_LIMIT) {
			throw new IllegalArgumentException(
					"WAF rule " + name + " limit must be at least " + MINIMUM_RATE_LIMIT + ", the lowest WAF allows");
		}
		if (paths.isEmpty()) {
			throw new IllegalArgumentException("WAF rule " + name + " must match at least one path");
		}

		// Requests the rule counts: the method, and one of the paths
		List<Object> pathMatches = new ArrayList<>();
		for (String path : paths) {
			if (!path.startsWith("/")) {
				throw new IllegalArgumentException("WAF rule " + name + " paths must start with /");
			}
			pathMatches.add(exactly(Map.of("UriPath", Map.of()), path));
		}
		Object pathMatch = (pathMatches.size() == 1) ? pathMatches.get(0)
				: Map.of("OrStatement", Map.of("Statements", pathMatches));
		Map<String, Object> scope = Map.of("AndStatement",
				Map.of("Statements", List.of(exactly(Map.of("Method", Map.of()), method), pathMatch)));

		Map<String, Object> rate = new LinkedHashMap<>();
		rate.put("Limit", limit);
		rate.put("EvaluationWindowSec", RATE_WINDOW_SECONDS);
		rate.put("AggregateKeyType", "IP");
		rate.put("ScopeDownStatement", scope);
		Map<String, Object> rule = new LinkedHashMap<>();
		rule.put("Name", name);
		rule.put("Action", Map.of("Block", Map.of()));
		rule.put("Statement", Map.of("RateBasedStatement", rate));
		rule.put("VisibilityConfig", visibility(name));

		Map<String, Object> existing = this.rules.get(name);
		if (existing != null) {
			if (existing.equals(rule)) {
				return; // same rule described again
			}
			throw new IllegalStateException("WAF rule " + name + " is described differently");
		}
		this.rules.put(name, rule);
	}

	/**
	 * Matches a part of the request exactly.
	 *
	 * @param field Part of the request, such as <code>UriPath</code>.
	 * @param value Value.
	 * @return Match statement.
	 */
	private static Map<String, Object> exactly(Map<String, Object> field, String value) {
		Map<String, Object> match = new LinkedHashMap<>();
		match.put("FieldToMatch", field);
		match.put("PositionalConstraint", "EXACTLY");
		match.put("SearchString", value);
		match.put("TextTransformations", List.of(Map.of("Priority", 0, "Type", "NONE")));
		return Map.of("ByteMatchStatement", match);
	}

	/**
	 * Metrics and sampled requests for a rule or the web ACL.
	 *
	 * @param name Metric name.
	 * @return Visibility configuration.
	 */
	static Map<String, Object> visibility(String name) {
		Map<String, Object> visibility = new LinkedHashMap<>();
		visibility.put("SampledRequestsEnabled", true);
		visibility.put("CloudWatchMetricsEnabled", true);
		visibility.put("MetricName", name);
		return visibility;
	}

	/**
	 * Obtains the number of rules.
	 *
	 * @return Number of rules.
	 */
	public synchronized int getRuleCount() {
		return this.rules.size();
	}

	/**
	 * Obtains the rules, with their priority in the order added.
	 *
	 * @return Rules, as JSON ready values.
	 */
	public synchronized List<Object> getRules() {
		List<Object> rules = new ArrayList<>();
		int priority = 0;
		for (Map<String, Object> rule : this.rules.values()) {
			Map<String, Object> withPriority = new LinkedHashMap<>(rule);
			withPriority.put("Priority", priority++);
			rules.add(withPriority);
		}
		return rules;
	}

}
