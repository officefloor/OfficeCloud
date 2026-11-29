package net.officefloor.cloud.cloudformation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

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
				variables.putAll(lambda.variables);
				function.getProperties().put("Environment", Map.of("Variables", variables));
			}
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
