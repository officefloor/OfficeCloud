package net.officefloor.cloud.cloudformation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * <p>
 * The content security policy of the front end, which every component adds
 * the sources it needs to: the front end its own, and back end modules theirs,
 * such as a bucket the browser uploads to directly.
 * <p>
 * Starts strict, allowing only the application's own origin, and is sent with
 * the front end's pages by the shared CloudFront distribution.
 *
 * @author Daniel Sagenschneider
 */
public class ContentSecurityPolicy implements ModelPart {

	/**
	 * Id the part is saved under.
	 */
	public static final String PART_ID = "content-security-policy";

	/**
	 * Directives and their sources before anything is added: only the
	 * application's own origin, no plugins, and never inside another site's
	 * frame.
	 */
	public static final Map<String, List<String>> DEFAULTS;

	static {
		Map<String, List<String>> defaults = new LinkedHashMap<>();
		defaults.put("default-src", List.of("'self'"));
		defaults.put("base-uri", List.of("'self'"));
		defaults.put("object-src", List.of("'none'"));
		defaults.put("frame-ancestors", List.of("'none'"));
		defaults.put("form-action", List.of("'self'"));
		DEFAULTS = java.util.Collections.unmodifiableMap(defaults);
	}

	/**
	 * Obtains the {@link ContentSecurityPolicy} of the template.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 * @return {@link ContentSecurityPolicy}.
	 */
	public static ContentSecurityPolicy of(CloudFormationTemplate template) {
		return template.part(ContentSecurityPolicy.class, ContentSecurityPolicy::new);
	}

	/**
	 * Sources added, by directive. A source is text, or a CloudFormation value
	 * such as a <code>Fn::Sub</code> of a bucket's address.
	 */
	private final Map<String, Set<Object>> sources = new LinkedHashMap<>();

	private ContentSecurityPolicy() {
	}

	/**
	 * Allows a source for a directive.
	 *
	 * @param directive Directive, such as <code>connect-src</code>.
	 * @param source    Source, such as <code>https://example.com</code>, or a
	 *                  CloudFormation value giving one.
	 * @throws IllegalArgumentException If not a valid directive or source.
	 */
	public synchronized void allow(String directive, Object source) throws IllegalArgumentException {
		if ((directive == null) || !directive.matches("[a-z][a-z-]*")) {
			throw new IllegalArgumentException("Invalid content security policy directive " + directive);
		}
		if (source instanceof String) {
			String text = ((String) source).trim();
			if (text.isEmpty() || text.matches(".*[;,\\s].*")) {
				throw new IllegalArgumentException(
						"Content security policy source for " + directive + " must be one source: " + source);
			}
			source = text;
		} else if (!(source instanceof Map)) {
			throw new IllegalArgumentException("Content security policy source must be text or a CloudFormation value");
		}
		this.sources.computeIfAbsent(directive, (key) -> new LinkedHashSet<>()).add(source);
	}

	/**
	 * Obtains the policy, as sent in the <code>Content-Security-Policy</code>
	 * header.
	 *
	 * @return Text, or a <code>Fn::Join</code> when a source is a CloudFormation
	 *         value.
	 */
	public synchronized Object getPolicy() {
		Map<String, Set<Object>> directives = new LinkedHashMap<>();
		for (Map.Entry<String, List<String>> entry : DEFAULTS.entrySet()) {
			directives.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
		}
		for (Map.Entry<String, Set<Object>> entry : this.sources.entrySet()) {
			// A source directive replaces default-src, so keeps the application's own
			Set<Object> sources = directives.computeIfAbsent(entry.getKey(),
					(key) -> key.endsWith("-src") ? new LinkedHashSet<>(List.of("'self'")) : new LinkedHashSet<>());
			if (sources.contains("'none'")) {
				sources.remove("'none'"); // something is now allowed
			}
			sources.addAll(entry.getValue());
		}

		// Join, as text when every source is text
		List<Object> parts = new ArrayList<>();
		boolean isText = true;
		boolean isFirst = true;
		for (Map.Entry<String, Set<Object>> entry : directives.entrySet()) {
			parts.add((isFirst ? "" : "; ") + entry.getKey());
			isFirst = false;
			for (Object source : entry.getValue()) {
				parts.add(" ");
				parts.add(source);
				isText &= (source instanceof String);
			}
		}
		if (isText) {
			StringBuilder policy = new StringBuilder();
			parts.forEach(policy::append);
			return policy.toString();
		}
		return Map.of("Fn::Join", List.of("", parts));
	}

	@Override
	public String getPartId() {
		return PART_ID;
	}

	@Override
	public synchronized Map<String, Object> save() {
		Map<String, Object> sources = new LinkedHashMap<>();
		for (Map.Entry<String, Set<Object>> entry : this.sources.entrySet()) {
			sources.put(entry.getKey(), new ArrayList<>(entry.getValue()));
		}
		return Map.of("Sources", sources);
	}

	/**
	 * Loads saved sources.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 * @param data     Saved by {@link #save()}.
	 */
	@SuppressWarnings("unchecked")
	static void load(CloudFormationTemplate template, Map<String, Object> data) {
		ContentSecurityPolicy policy = of(template);
		for (Map.Entry<String, Object> entry : ((Map<String, Object>) data.getOrDefault("Sources", Map.of()))
				.entrySet()) {
			for (Object source : (List<Object>) entry.getValue()) {
				policy.allow(entry.getKey(), source);
			}
		}
	}

}
