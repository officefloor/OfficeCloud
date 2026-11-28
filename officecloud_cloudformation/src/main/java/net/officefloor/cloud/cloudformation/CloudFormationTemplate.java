package net.officefloor.cloud.cloudformation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * <p>
 * CloudFormation template that modules add their infrastructure to while
 * OfficeFloor compiles the application.
 * <p>
 * Adding the same resource twice, such as when two applications use the same
 * table, keeps one when they agree, and fails clearly when they differ.
 *
 * @author Daniel Sagenschneider
 */
public class CloudFormationTemplate {

	/**
	 * Creates a <code>Ref</code> to a resource.
	 *
	 * @param logicalId Logical id of the resource.
	 * @return <code>Ref</code>.
	 */
	public static Map<String, Object> ref(String logicalId) {
		return Map.of("Ref", logicalId);
	}

	/**
	 * Creates a <code>Fn::GetAtt</code> of a resource.
	 *
	 * @param logicalId Logical id of the resource.
	 * @param attribute Attribute, such as <code>Arn</code>.
	 * @return <code>Fn::GetAtt</code>.
	 */
	public static Map<String, Object> getAtt(String logicalId, String attribute) {
		return Map.of("Fn::GetAtt", List.of(logicalId, attribute));
	}

	/**
	 * Creates a logical id from a name, such as a table name.
	 *
	 * @param prefix Prefix, such as <code>Table</code>.
	 * @param name   Name.
	 * @return Logical id: letters and digits only.
	 */
	public static String logicalId(String prefix, String name) {
		StringBuilder id = new StringBuilder(prefix);
		boolean isUpper = true;
		for (char character : name.toCharArray()) {
			if (Character.isLetterOrDigit(character) && (character < 128)) {
				id.append(isUpper ? Character.toUpperCase(character) : character);
				isUpper = false;
			} else {
				isUpper = true;
			}
		}
		return id.toString();
	}

	/**
	 * A resource of the template.
	 */
	public static class Resource {

		private final String type;

		private final Map<String, Object> properties;

		private Resource(String type, Map<String, Object> properties) {
			this.type = type;
			this.properties = properties;
		}

		/**
		 * Obtains the resource type, such as <code>AWS::DynamoDB::Table</code>.
		 *
		 * @return Resource type.
		 */
		public String getType() {
			return this.type;
		}

		/**
		 * Obtains the properties. These may be changed, such as by a test to raise
		 * capacity.
		 *
		 * @return Properties.
		 */
		public Map<String, Object> getProperties() {
			return this.properties;
		}
	}

	/**
	 * IAM statement the running application needs.
	 */
	public static class Statement {

		private final List<String> actions;

		private final Object resource;

		private Statement(List<String> actions, Object resource) {
			this.actions = List.copyOf(actions);
			this.resource = resource;
		}

		public List<String> getActions() {
			return this.actions;
		}

		public Object getResource() {
			return this.resource;
		}
	}

	private final Map<String, Resource> resources = new LinkedHashMap<>();

	private final List<Statement> statements = new ArrayList<>();

	private final Map<String, Object> outputs = new LinkedHashMap<>();

	private int version = 0;

	/**
	 * Adds a resource.
	 *
	 * @param logicalId  Logical id.
	 * @param type       Resource type, such as <code>AWS::DynamoDB::Table</code>.
	 * @param properties Properties.
	 * @return The {@link Resource}.
	 * @throws IllegalStateException If a different resource has the logical id.
	 */
	public synchronized Resource addResource(String logicalId, String type, Map<String, Object> properties)
			throws IllegalStateException {
		Resource existing = this.resources.get(logicalId);
		if (existing != null) {
			if (existing.type.equals(type) && existing.properties.equals(properties)) {
				return existing; // same resource asked for again
			}
			throw new IllegalStateException("Resource " + logicalId + " is asked for with different settings");
		}
		Resource resource = new Resource(type, new LinkedHashMap<>(properties));
		this.resources.put(logicalId, resource);
		this.version++;
		return resource;
	}

	/**
	 * Allows the running application an IAM action on a resource.
	 *
	 * @param actions  Actions, such as <code>dynamodb:GetItem</code>.
	 * @param resource Resource, such as a <code>Fn::GetAtt</code> of its ARN.
	 */
	public synchronized void allow(List<String> actions, Object resource) {
		for (Statement statement : this.statements) {
			if (statement.actions.equals(actions) && statement.resource.equals(resource)) {
				return;
			}
		}
		this.statements.add(new Statement(actions, resource));
		this.version++;
	}

	/**
	 * Adds an output.
	 *
	 * @param name  Name.
	 * @param value Value.
	 */
	public synchronized void output(String name, Object value) {
		Object existing = this.outputs.putIfAbsent(name, value);
		if ((existing != null) && !existing.equals(value)) {
			throw new IllegalStateException("Output " + name + " is given different values");
		}
		if (existing == null) {
			this.version++;
		}
	}

	/**
	 * Obtains the resources.
	 *
	 * @return Resources by logical id.
	 */
	public synchronized Map<String, Resource> getResources() {
		return Collections.unmodifiableMap(new LinkedHashMap<>(this.resources));
	}

	/**
	 * Obtains the IAM statements the running application needs.
	 *
	 * @return {@link Statement} instances.
	 */
	public synchronized List<Statement> getStatements() {
		return List.copyOf(this.statements);
	}

	/**
	 * Changes the properties of every resource of a type, such as to raise
	 * capacity in tests.
	 *
	 * @param type   Resource type.
	 * @param change Changes the properties.
	 */
	public synchronized void adjust(String type, Consumer<Map<String, Object>> change) {
		for (Resource resource : this.resources.values()) {
			if (resource.type.equals(type)) {
				change.accept(resource.properties);
			}
		}
	}

	/**
	 * Obtains the version, which changes whenever something is added, so a
	 * deployment knows whether it is up to date.
	 *
	 * @return Version.
	 */
	public synchronized int getVersion() {
		return this.version;
	}

	/**
	 * Indicates whether nothing has been added.
	 *
	 * @return <code>true</code> if empty.
	 */
	public synchronized boolean isEmpty() {
		return this.resources.isEmpty();
	}

	/**
	 * Writes the template as JSON.
	 *
	 * @return Template as JSON.
	 */
	public synchronized String toJson() {
		Map<String, Object> template = new LinkedHashMap<>();
		template.put("AWSTemplateFormatVersion", "2010-09-09");
		Map<String, Object> resources = new LinkedHashMap<>();
		for (Map.Entry<String, Resource> entry : this.resources.entrySet()) {
			Map<String, Object> resource = new LinkedHashMap<>();
			resource.put("Type", entry.getValue().type);
			resource.put("Properties", entry.getValue().properties);
			resources.put(entry.getKey(), resource);
		}
		template.put("Resources", resources);
		if (!this.outputs.isEmpty()) {
			Map<String, Object> outputs = new LinkedHashMap<>();
			for (Map.Entry<String, Object> entry : this.outputs.entrySet()) {
				outputs.put(entry.getKey(), Map.of("Value", entry.getValue()));
			}
			template.put("Outputs", outputs);
		}
		StringBuilder json = new StringBuilder();
		Json.write(template, json);
		return json.toString();
	}

	/**
	 * Obtains the IAM policy document for the running application's role.
	 *
	 * @return Policy document, as a JSON ready value.
	 */
	public synchronized Map<String, Object> policyDocument() {
		List<Object> statements = new ArrayList<>();
		for (Statement statement : this.statements) {
			Map<String, Object> json = new LinkedHashMap<>();
			json.put("Effect", "Allow");
			json.put("Action", statement.actions);
			json.put("Resource", statement.resource);
			statements.add(json);
		}
		Map<String, Object> policy = new LinkedHashMap<>();
		policy.put("Version", "2012-10-17");
		policy.put("Statement", statements);
		return policy;
	}

}
