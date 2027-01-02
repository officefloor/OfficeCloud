package net.officefloor.cloud.cloudformation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * <p>
 * The code that runs, such as each application's Lambda function, with its
 * role and settings.
 * <p>
 * Once every component has described itself, each workload's role holds only
 * the IAM statements of its own component, and each function receives only
 * its own component's settings, as environment variables. So several
 * applications deployed together each keep least access.
 *
 * @author Daniel Sagenschneider
 */
public class Workloads implements ModelPart {

	/**
	 * Id the part is saved under.
	 */
	public static final String PART_ID = "workloads";

	/**
	 * Obtains the {@link Workloads} of the template.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 * @return {@link Workloads}.
	 */
	public static Workloads of(CloudFormationTemplate template) {
		Workloads workloads = template.part(Workloads.class, Workloads::new);
		template.beforeWrite(PART_ID, (complete) -> complete.part(Workloads.class, Workloads::new).write(complete));
		return workloads;
	}

	/**
	 * A Lambda function and its role.
	 */
	private static class Lambda {

		private final String component;

		private final String roleId;

		private final List<Object> policies;

		private final String functionId;

		private final Map<String, Object> variables;

		private Lambda(String component, String roleId, List<Object> policies, String functionId,
				Map<String, Object> variables) {
			this.component = component;
			this.roleId = roleId;
			this.policies = List.copyOf(policies);
			this.functionId = functionId;
			this.variables = new LinkedHashMap<>(variables);
		}
	}

	private final Map<String, Lambda> lambdas = new LinkedHashMap<>();

	private Workloads() {
	}

	/**
	 * Adds a Lambda function, already in the template, whose role and settings
	 * are completed from its component.
	 *
	 * @param component  Component, or <code>null</code> for every statement and
	 *                   setting.
	 * @param roleId     Logical id of its role.
	 * @param policies   Policies of its own the role always has, such as writing
	 *                   to its logs.
	 * @param functionId Logical id of the function.
	 * @param variables  Environment variables of its own, such as JVM options.
	 * @throws IllegalStateException If the function is added differently.
	 */
	public synchronized void lambda(String component, String roleId, List<Object> policies, String functionId,
			Map<String, Object> variables) throws IllegalStateException {
		Lambda lambda = new Lambda(component, roleId, policies, functionId, variables);
		Lambda existing = this.lambdas.get(functionId);
		if (existing != null) {
			if (java.util.Objects.equals(existing.component, component) && existing.roleId.equals(roleId)
					&& existing.policies.equals(lambda.policies) && existing.variables.equals(lambda.variables)) {
				return; // same described again
			}
			throw new IllegalStateException("Function " + functionId + " is described differently");
		}
		this.lambdas.put(functionId, lambda);
	}

	/**
	 * Completes each workload's role and settings.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 */
	private synchronized void write(CloudFormationTemplate template) {
		Map<String, CloudFormationTemplate.Resource> resources = template.getResources();
		for (Lambda lambda : this.lambdas.values()) {

			// Role: its own policies, and what its component's modules declared
			CloudFormationTemplate.Resource role = resources.get(lambda.roleId);
			if (role != null) {
				List<Object> policies = new ArrayList<>(lambda.policies);
				Map<String, Object> application = template.policyDocument(lambda.component);
				if (!((List<?>) application.get("Statement")).isEmpty()) {
					policies.add(Map.of("PolicyName", "application", "PolicyDocument", application));
				}
				role.getProperties().put("Policies", policies);
			}

			// Function: its component's settings as environment variables
			CloudFormationTemplate.Resource function = resources.get(lambda.functionId);
			if (function != null) {
				Map<String, Object> variables = new TreeMap<>();
				for (Map.Entry<String, Object> setting : template.getSettings(lambda.component).entrySet()) {
					variables.put(AwsDeployment.environmentVariable(setting.getKey()), setting.getValue());
				}
				if (template.getParameters().containsKey(FrontDoor.ORIGIN_PARAMETER)) {
					// Every function, whichever component it is for
					variables.put(AwsDeployment.environmentVariable(FrontDoor.ORIGIN_SETTING),
							CloudFormationTemplate.ref(FrontDoor.ORIGIN_PARAMETER));
				}
				if (template.getParameters().containsKey(FrontDoor.DOOR_KEY_PARAMETER)) {
					variables.put(AwsDeployment.environmentVariable(FrontDoor.DOOR_KEY_SETTING),
							CloudFormationTemplate.ref(FrontDoor.DOOR_KEY_PARAMETER));
				}
				variables.putAll(lambda.variables);
				function.getProperties().put("Environment", Map.of("Variables", variables));

				// Each version published again whenever the code or settings change,
				// without the parameters that are secret, as descriptions are shown
				Set<String> shown = new TreeSet<>(template.getParameters().keySet());
				shown.removeAll(template.getGeneratedParameters());
				for (CloudFormationTemplate.Resource version : resources.values()) {
					if ("AWS::Lambda::Version".equals(version.getType()) && CloudFormationTemplate.ref(lambda.functionId)
							.equals(version.getProperties().get("FunctionName"))) {
						version.getProperties().put("Description",
								versionDescription(function.getProperties(), shown));
					}
				}
			}
		}
	}

	/**
	 * <p>
	 * Obtains the description of a function's version, which changes whenever
	 * the function would change, so a new version is published.
	 * <p>
	 * It holds a hash of the function's properties, and each parameter they
	 * name, such as the key of the uploaded code, whose values are known only as
	 * it is deployed.
	 *
	 * @param function   Properties of the function.
	 * @param parameters Names of the template's parameters.
	 * @return Description, a <code>Fn::Join</code> of the hash and the
	 *         parameters.
	 */
	static Object versionDescription(Map<String, Object> function, Set<String> parameters) {
		StringBuilder canonical = new StringBuilder();
		Set<String> named = new TreeSet<>();
		canonical(function, canonical, parameters, named);
		String hash;
		try {
			hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(canonical.toString().getBytes(StandardCharsets.UTF_8))).substring(0, 16);
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("No SHA-256", ex);
		}
		List<Object> parts = new ArrayList<>();
		parts.add(hash);
		for (String parameter : named) {
			parts.add(CloudFormationTemplate.ref(parameter));
		}
		return Map.of("Fn::Join", List.of(" ", parts));
	}

	/**
	 * Writes a value in one form whatever the order of its maps, noting each
	 * parameter it names.
	 */
	private static void canonical(Object value, StringBuilder canonical, Set<String> parameters,
			Set<String> named) {
		if (value instanceof Map<?, ?> map) {
			if ((map.size() == 1) && (map.get("Ref") instanceof String ref) && parameters.contains(ref)) {
				named.add(ref);
			}
			canonical.append('{');
			for (Map.Entry<?, ?> entry : new TreeMap<>(map).entrySet()) {
				canonical.append(entry.getKey()).append('=');
				canonical(entry.getValue(), canonical, parameters, named);
				canonical.append(',');
			}
			canonical.append('}');
		} else if (value instanceof List<?> list) {
			canonical.append('[');
			for (Object item : list) {
				canonical(item, canonical, parameters, named);
				canonical.append(',');
			}
			canonical.append(']');
		} else {
			canonical.append(value);
		}
	}

	/*
	 * ================= ModelPart =====================
	 */

	@Override
	public String getPartId() {
		return PART_ID;
	}

	@Override
	public synchronized Map<String, Object> save() {
		List<Object> lambdas = new ArrayList<>();
		for (Lambda lambda : this.lambdas.values()) {
			Map<String, Object> saved = new LinkedHashMap<>();
			saved.put("RoleId", lambda.roleId);
			saved.put("Policies", lambda.policies);
			saved.put("FunctionId", lambda.functionId);
			saved.put("Variables", lambda.variables);
			lambdas.add(saved);
		}
		return Map.of("Lambdas", lambdas);
	}

	/**
	 * Loads saved workloads, for the component being loaded.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 * @param data     Saved by {@link #save()}.
	 */
	@SuppressWarnings("unchecked")
	static void load(CloudFormationTemplate template, Map<String, Object> data) {
		Workloads workloads = of(template);
		for (Object item : (List<Object>) data.getOrDefault("Lambdas", List.of())) {
			Map<String, Object> lambda = (Map<String, Object>) item;
			workloads.lambda(template.getComponent(), (String) lambda.get("RoleId"),
					(List<Object>) lambda.get("Policies"), (String) lambda.get("FunctionId"),
					(Map<String, Object>) lambda.get("Variables"));
		}
	}

}
