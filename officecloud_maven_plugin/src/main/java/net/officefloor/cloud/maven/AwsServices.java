package net.officefloor.cloud.maven;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import tools.jackson.databind.ObjectMapper;

import net.officefloor.cloud.cloudformation.ApplicationAssembly;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.ComponentDefinition;
import net.officefloor.cloud.cloudformation.WebAcl;

/**
 * <p>
 * The AWS services a component uses, from what an application using it
 * describes: the resources it creates, the actions its code is allowed, its
 * secrets and its WAF rules.
 * <p>
 * Generated, so the list can not be wrong. Costs are never given, as AWS
 * changes its prices and a released component can not change.
 *
 * @author Daniel Sagenschneider
 */
public class AwsServices {

	/**
	 * Services by the namespace of a resource type, such as <code>Cognito</code>
	 * of <code>AWS::Cognito::UserPool</code>.
	 */
	private static final Map<String, String> BY_RESOURCE = Map.ofEntries(Map.entry("Cognito", "Amazon Cognito"),
			Map.entry("DynamoDB", "Amazon DynamoDB"), Map.entry("DSQL", "Amazon Aurora DSQL"),
			Map.entry("S3", "Amazon S3"), Map.entry("SES", "Amazon SES"), Map.entry("Lambda", "AWS Lambda"),
			Map.entry("IAM", "AWS IAM"), Map.entry("Logs", "Amazon CloudWatch Logs"),
			Map.entry("CloudWatch", "Amazon CloudWatch"), Map.entry("CloudFront", "Amazon CloudFront"),
			Map.entry("PricingPlanManager", "Amazon CloudFront"), // the distribution's flat rate plan
			Map.entry("WAFv2", "AWS WAF"), Map.entry("SSM", "AWS Systems Manager Parameter Store"),
			Map.entry("KMS", "AWS KMS"), Map.entry("Events", "Amazon EventBridge"), Map.entry("SQS", "Amazon SQS"),
			Map.entry("SNS", "Amazon SNS"));

	/**
	 * Services by the prefix of an IAM action, such as <code>cognito-idp</code>
	 * of <code>cognito-idp:AdminCreateUser</code>.
	 */
	private static final Map<String, String> BY_ACTION = Map.ofEntries(Map.entry("cognito-idp", "Amazon Cognito"),
			Map.entry("dynamodb", "Amazon DynamoDB"), Map.entry("dsql", "Amazon Aurora DSQL"),
			Map.entry("s3", "Amazon S3"), Map.entry("ses", "Amazon SES"), Map.entry("lambda", "AWS Lambda"),
			Map.entry("iam", "AWS IAM"), Map.entry("logs", "Amazon CloudWatch Logs"), Map.entry("cloudwatch", "Amazon CloudWatch"),
			Map.entry("ssm", "AWS Systems Manager Parameter Store"), Map.entry("kms", "AWS KMS"),
			Map.entry("events", "Amazon EventBridge"), Map.entry("sqs", "Amazon SQS"), Map.entry("sns", "Amazon SNS"));

	/**
	 * Service keeping secrets, as secure strings.
	 */
	private static final String SECRETS = "AWS Systems Manager Parameter Store";

	/**
	 * Service of WAF rules.
	 */
	private static final String WAF = "AWS WAF";

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Obtains the services used, from a component definition.
	 *
	 * @param definition Component definition, as JSON.
	 * @return Services, each <code>{ "service", "resources" }</code>, sorted by
	 *         service, with the resource types each creates.
	 * @throws IllegalArgumentException If a resource type or action names a
	 *                                  service not known here.
	 */
	@SuppressWarnings("unchecked")
	public static List<Map<String, Object>> of(String definition) throws IllegalArgumentException {
		Map<String, Object> described;
		try {
			described = mapper.readValue(definition, Map.class);
		} catch (Exception ex) {
			throw new IllegalArgumentException("Component definition is not valid JSON");
		}
		Map<String, TreeSet<String>> services = new TreeMap<>();

		// Resources created, by the component and when put together to deploy,
		// such as the distribution and web ACL hosting puts the application behind
		List<String> types = new ArrayList<>();
		for (Object resource : ((Map<String, Object>) described.getOrDefault("Resources", Map.of())).values()) {
			types.add((String) ((Map<String, Object>) resource).get("Type"));
		}
		if (ComponentDefinition.FORMAT.equals(described.get("Format"))) {
			CloudFormationTemplate assembled = new ApplicationAssembly(List.of(ComponentDefinition.read(definition)))
					.getTemplate();
			List<CloudFormationTemplate> stacks = new ArrayList<>();
			stacks.add(assembled);
			stacks.addAll(assembled.getStacks().values());
			for (CloudFormationTemplate stack : stacks) {
				for (CloudFormationTemplate.Resource resource : stack.getResources().values()) {
					types.add(resource.getType());
				}
			}
		}
		for (String type : types) {
			String[] parts = (type == null) ? new String[0] : type.split("::");
			String service = (parts.length == 3) && "AWS".equals(parts[0]) ? BY_RESOURCE.get(parts[1]) : null;
			if (service == null) {
				throw new IllegalArgumentException("No AWS service is known for resource type " + type
						+ ". Add it to " + AwsServices.class.getName());
			}
			services.computeIfAbsent(service, (key) -> new TreeSet<>()).add(type);
		}

		// Called by the code
		for (Object statement : (List<Object>) described.getOrDefault("Statements", List.of())) {
			for (Object action : (List<Object>) ((Map<String, Object>) statement).getOrDefault("Action", List.of())) {
				String prefix = String.valueOf(action).split(":")[0];
				String service = BY_ACTION.get(prefix);
				if (service == null) {
					throw new IllegalArgumentException("No AWS service is known for action " + action + ". Add "
							+ prefix + " to " + AwsServices.class.getName());
				}
				services.computeIfAbsent(service, (key) -> new TreeSet<>());
			}
		}

		// Secrets and WAF rules
		if (!((List<Object>) described.getOrDefault("Secrets", List.of())).isEmpty()) {
			services.computeIfAbsent(SECRETS, (key) -> new TreeSet<>());
		}
		if (((Map<String, Object>) described.getOrDefault("Parts", Map.of())).containsKey(WebAcl.PART_ID)) {
			services.computeIfAbsent(WAF, (key) -> new TreeSet<>());
		}

		// As listed
		List<Map<String, Object>> list = new ArrayList<>();
		for (Map.Entry<String, TreeSet<String>> entry : services.entrySet()) {
			Map<String, Object> service = new LinkedHashMap<>();
			service.put("service", entry.getKey());
			service.put("resources", new ArrayList<>(entry.getValue()));
			list.add(service);
		}
		return list;
	}

	private AwsServices() {
	}

}
