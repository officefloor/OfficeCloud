package net.officefloor.cloud.cloudformation;

import java.util.regex.Pattern;

/**
 * A value a component gives for elsewhere, such as the callback address a
 * provider's console needs, worked out by the component's own code.
 *
 * @author Daniel Sagenschneider
 */
public final class ComponentValue {

	/**
	 * Valid id, as for a component's name.
	 */
	private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]{0,39}");

	private final String id;

	private final String description;

	private final String value;

	/**
	 * Instantiate.
	 *
	 * @param id          Id.
	 * @param description Where the value goes, such as the field of a
	 *                    provider's console.
	 * @param value       Value. Never a secret.
	 * @throws IllegalArgumentException If not valid.
	 */
	public ComponentValue(String id, String description, String value) throws IllegalArgumentException {
		if ((id == null) || !ID.matcher(id).matches()) {
			throw new IllegalArgumentException("A value's id must be lower case letters, digits and hyphens,"
					+ " starting with a letter, up to 40 long, not " + id);
		}
		if ((description == null) || description.isBlank()) {
			throw new IllegalArgumentException("Value " + id + " needs a description");
		}
		if ((value == null) || value.isBlank()) {
			throw new IllegalArgumentException("Value " + id + " needs a value");
		}
		this.id = id;
		this.description = description;
		this.value = value;
	}

	/**
	 * Obtains the id.
	 *
	 * @return Id.
	 */
	public String getId() {
		return this.id;
	}

	/**
	 * Obtains where the value goes.
	 *
	 * @return Description.
	 */
	public String getDescription() {
		return this.description;
	}

	/**
	 * Obtains the value.
	 *
	 * @return Value.
	 */
	public String getValue() {
		return this.value;
	}

	@Override
	public String toString() {
		return "Value " + this.id + "=" + this.value;
	}

}
