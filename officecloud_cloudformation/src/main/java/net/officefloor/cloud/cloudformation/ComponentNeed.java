package net.officefloor.cloud.cloudformation;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * <p>
 * What must be collected before a component works, each with a fixed id:
 * <ul>
 * <li>a setting the AI may give, such as a domain, kept in the settings of the
 * component reading it, as {@link ComponentSettings} says,</li>
 * <li>a secret the person types, saved straight to Parameter Store, never
 * through the AI, or</li>
 * <li>a file the person gives, such as Google's client file, from which the
 * component's own code reads its secrets.</li>
 * </ul>
 * <p>
 * Being data, apart from reading a file, it is written into the component's
 * description, so the catalogue says what is needed without running code.
 *
 * @author Daniel Sagenschneider
 */
public final class ComponentNeed {

	/**
	 * Kind of {@link ComponentNeed}.
	 */
	public static enum Kind {

		/**
		 * A setting the AI may give.
		 */
		SETTING,

		/**
		 * A secret the person types.
		 */
		SECRET,

		/**
		 * A file the person gives.
		 */
		FILE
	}

	/**
	 * Reads the secrets from a file the person gives.
	 */
	@FunctionalInterface
	public static interface FileReader {

		/**
		 * Reads the secrets from the file.
		 *
		 * @param file Content of the file.
		 * @return Each secret's value, by its name.
		 * @throws IllegalArgumentException If not the file expected. The message
		 *                                  says why, never with any of the file's
		 *                                  content.
		 */
		Map<String, String> read(byte[] file) throws IllegalArgumentException;
	}

	/**
	 * Valid id, as for a component's name.
	 */
	private static final Pattern ID = Pattern.compile("[a-z][a-z0-9-]{0,39}");

	/**
	 * Creates a {@link ComponentNeed} for a setting the AI may give.
	 *
	 * @param id          Id.
	 * @param description What the setting is, for the AI.
	 * @param property    Setting holding it, qualified by the component reading
	 *                    it, such as <code>cognito.domain</code>.
	 * @param pattern     Regular expression the value must match, or
	 *                    <code>null</code> for any value that is not blank.
	 * @return {@link ComponentNeed}.
	 * @throws IllegalArgumentException If not valid.
	 */
	public static ComponentNeed setting(String id, String description, String property, String pattern)
			throws IllegalArgumentException {
		if ((property == null) || property.isBlank()) {
			throw new IllegalArgumentException("Need " + id + " needs a property");
		}
		ComponentSettings.name(property);
		if (pattern != null) {
			Pattern.compile(pattern);
		}
		return new ComponentNeed(id, Kind.SETTING, description, property, pattern, List.of(), null);
	}

	/**
	 * Creates a {@link ComponentNeed} for a secret the person types.
	 *
	 * @param id          Id.
	 * @param description What the secret is, and where the person finds it.
	 * @param secret      Name of the secret, as the application reads it.
	 * @return {@link ComponentNeed}.
	 * @throws IllegalArgumentException If not valid.
	 */
	public static ComponentNeed secret(String id, String description, String secret)
			throws IllegalArgumentException {
		return new ComponentNeed(id, Kind.SECRET, description, null, null, List.of(secret), null);
	}

	/**
	 * Creates a {@link ComponentNeed} for a file the person gives.
	 *
	 * @param id          Id.
	 * @param description What the file is, and where the person finds it.
	 * @param secrets     Names of the secrets read from the file.
	 * @param reader      {@link FileReader}.
	 * @return {@link ComponentNeed}.
	 * @throws IllegalArgumentException If not valid.
	 */
	public static ComponentNeed file(String id, String description, List<String> secrets, FileReader reader)
			throws IllegalArgumentException {
		if (reader == null) {
			throw new IllegalArgumentException("Need " + id + " needs a reader of its file");
		}
		return new ComponentNeed(id, Kind.FILE, description, null, null, secrets, reader);
	}

	private final String id;

	private final Kind kind;

	private final String description;

	private final String property;

	private final String pattern;

	private final List<String> secrets;

	private final FileReader reader;

	/**
	 * Instantiate.
	 */
	private ComponentNeed(String id, Kind kind, String description, String property, String pattern,
			List<String> secrets, FileReader reader) throws IllegalArgumentException {
		if ((id == null) || !ID.matcher(id).matches()) {
			throw new IllegalArgumentException("A need's id must be lower case letters, digits and hyphens,"
					+ " starting with a letter, up to 40 long, not " + id);
		}
		if ((description == null) || description.isBlank()) {
			throw new IllegalArgumentException("Need " + id + " needs a description");
		}
		if ((secrets == null) || ((kind != Kind.SETTING) && secrets.isEmpty())) {
			throw new IllegalArgumentException("Need " + id + " needs the names of its secrets");
		}
		for (String secret : secrets) {
			if ((secret == null) || secret.isBlank()) {
				throw new IllegalArgumentException("Need " + id + " has a secret with no name");
			}
		}
		if (Set.copyOf(secrets).size() != secrets.size()) {
			throw new IllegalArgumentException("Need " + id + " names a secret twice");
		}
		this.id = id;
		this.kind = kind;
		this.description = description;
		this.property = property;
		this.pattern = pattern;
		this.secrets = List.copyOf(secrets);
		this.reader = reader;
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
	 * Obtains the {@link Kind}.
	 *
	 * @return {@link Kind}.
	 */
	public Kind getKind() {
		return this.kind;
	}

	/**
	 * Obtains the description.
	 *
	 * @return Description.
	 */
	public String getDescription() {
		return this.description;
	}

	/**
	 * Obtains the property holding a setting.
	 *
	 * @return Property, or empty if not a setting.
	 */
	public Optional<String> getProperty() {
		return Optional.ofNullable(this.property);
	}

	/**
	 * Obtains the regular expression a setting must match.
	 *
	 * @return Regular expression, or empty if any value not blank.
	 */
	public Optional<String> getPattern() {
		return Optional.ofNullable(this.pattern);
	}

	/**
	 * Obtains the names of the secrets collected.
	 *
	 * @return Names of the secrets, empty for a setting.
	 */
	public List<String> getSecrets() {
		return this.secrets;
	}

	/**
	 * Checks a setting's value.
	 *
	 * @param value Value.
	 * @return <code>true</code> if valid.
	 */
	public boolean isValidSetting(String value) {
		if ((this.kind != Kind.SETTING) || (value == null) || value.isBlank()) {
			return false;
		}
		return (this.pattern == null) || Pattern.matches(this.pattern, value);
	}

	/**
	 * Reads the secrets from a file the person gives, checking it gives exactly
	 * the secrets named, each not blank.
	 *
	 * @param file Content of the file.
	 * @return Each secret's value, by its name.
	 * @throws IllegalArgumentException If not the file expected, never with any
	 *                                  of its content.
	 */
	public Map<String, String> readFile(byte[] file) throws IllegalArgumentException {
		if (this.kind != Kind.FILE) {
			throw new IllegalArgumentException("Need " + this.id + " is not a file");
		}
		if ((file == null) || (file.length == 0)) {
			throw new IllegalArgumentException("The file is empty");
		}
		Map<String, String> read = this.reader.read(file);
		if ((read == null) || !read.keySet().equals(Set.copyOf(this.secrets))) {
			throw new IllegalArgumentException("The file did not give " + String.join(", ", this.secrets));
		}
		for (Map.Entry<String, String> entry : read.entrySet()) {
			if ((entry.getValue() == null) || entry.getValue().isBlank()) {
				throw new IllegalArgumentException("The file gave no " + entry.getKey());
			}
		}
		return Map.copyOf(read);
	}

	/**
	 * Obtains the need as data, for the component's description. A file's
	 * reader is code, so is not kept.
	 *
	 * @return Need as data: <code>id</code>, <code>kind</code>,
	 *         <code>description</code>, <code>secrets</code>, and for a setting
	 *         its <code>property</code> and any <code>pattern</code>.
	 */
	public Map<String, Object> toDescription() {
		Map<String, Object> description = new java.util.LinkedHashMap<>();
		description.put("id", this.id);
		description.put("kind", this.kind.name().toLowerCase());
		description.put("description", this.description);
		if (this.property != null) {
			description.put("property", this.property);
		}
		if (this.pattern != null) {
			description.put("pattern", this.pattern);
		}
		description.put("secrets", this.secrets);
		return description;
	}

	/**
	 * Reads a need from a component's description. A file need read this way
	 * can not read its file, which only the component's own code does.
	 *
	 * @param description Need as data, from {@link #toDescription()}.
	 * @return {@link ComponentNeed}.
	 * @throws IllegalArgumentException If not a valid need.
	 */
	@SuppressWarnings("unchecked")
	public static ComponentNeed fromDescription(Map<String, Object> description) throws IllegalArgumentException {
		Object kind = description.get("kind");
		Object secrets = description.getOrDefault("secrets", List.of());
		if (!(secrets instanceof List)) {
			throw new IllegalArgumentException("A need's secrets must be a list");
		}
		String id = String.valueOf(description.get("id"));
		String text = (String) description.get("description");
		switch (String.valueOf(kind)) {
		case "setting":
			return setting(id, text, (String) description.get("property"), (String) description.get("pattern"));
		case "secret":
			if (((List<Object>) secrets).size() != 1) {
				throw new IllegalArgumentException("Need " + id + " is a secret, so names one");
			}
			return secret(id, text, String.valueOf(((List<Object>) secrets).get(0)));
		case "file":
			return new ComponentNeed(id, Kind.FILE, text, null, null,
					((List<Object>) secrets).stream().map(String::valueOf).toList(), (file) -> {
						throw new IllegalArgumentException("Only the component's own code reads its file");
					});
		default:
			throw new IllegalArgumentException("Need " + id + " is of no kind known: " + kind);
		}
	}

	@Override
	public String toString() {
		return "Need " + this.id + " (" + this.kind + ")";
	}

}
