package net.officefloor.cloud.cloudformation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * What the deployer uploads from a component's built artifact, saved as data in
 * the component's definition and the manifest.
 * <p>
 * The deployer is given each component's artifact: a code archive, or a folder
 * of files. The types are:
 * <ul>
 * <li>{@link #LAMBDA_CODE}: the artifact is the function's code archive,
 * uploaded to the code bucket under a key given in the parameter named by
 * {@link #PARAMETER}.</li>
 * <li>{@link #FILES}: the artifact is a folder, whose files are uploaded to the
 * bucket named by the stack output {@link #OUTPUT}, leaving out the paths
 * starting with any of {@link #EXCLUDE}.</li>
 * </ul>
 *
 * @author Daniel Sagenschneider
 */
public final class Upload {

	/**
	 * Type uploading a function's code archive.
	 */
	public static final String LAMBDA_CODE = "lambda-code";

	/**
	 * Type uploading a folder of files to a bucket.
	 */
	public static final String FILES = "files";

	/**
	 * Setting of {@link #LAMBDA_CODE}: the parameter given the key of the code.
	 */
	public static final String PARAMETER = "Parameter";

	/**
	 * Setting of {@link #FILES}: the stack output giving the bucket's name.
	 */
	public static final String OUTPUT = "Output";

	/**
	 * Setting of {@link #FILES}: paths left out, such as
	 * <code>.officecloud/</code>.
	 */
	public static final String EXCLUDE = "Exclude";

	private final String type;

	private final Map<String, Object> settings;

	private final String component;

	/**
	 * Instantiate.
	 *
	 * @param type      Type, {@link #LAMBDA_CODE} or {@link #FILES}.
	 * @param settings  Settings of the type.
	 * @param component Component whose artifact is uploaded.
	 * @throws IllegalArgumentException If not a known type, or missing settings.
	 */
	public Upload(String type, Map<String, Object> settings, String component) throws IllegalArgumentException {
		this.type = type;
		this.settings = Map.copyOf(settings);
		this.component = component;
		switch (String.valueOf(type)) {
		case LAMBDA_CODE:
			if (!(settings.get(PARAMETER) instanceof String)) {
				throw new IllegalArgumentException("Upload of Lambda code needs its " + PARAMETER);
			}
			break;
		case FILES:
			if (!(settings.get(OUTPUT) instanceof String)) {
				throw new IllegalArgumentException("Upload of files needs the " + OUTPUT + " naming the bucket");
			}
			Object exclude = settings.getOrDefault(EXCLUDE, List.of());
			if (!(exclude instanceof List) || ((List<?>) exclude).stream().anyMatch((path) -> !(path instanceof String))) {
				throw new IllegalArgumentException("Upload of files needs " + EXCLUDE + " as a list of paths");
			}
			break;
		default:
			throw new IllegalArgumentException("Unknown upload type " + type);
		}
	}

	/**
	 * Obtains the type.
	 *
	 * @return Type.
	 */
	public String getType() {
		return this.type;
	}

	/**
	 * Obtains the settings.
	 *
	 * @return Settings.
	 */
	public Map<String, Object> getSettings() {
		return this.settings;
	}

	/**
	 * Obtains the component whose artifact is uploaded.
	 *
	 * @return Component.
	 */
	public String getComponent() {
		return this.component;
	}

	/**
	 * Saves the upload.
	 *
	 * @param isWithComponent Whether to name the component, as in the manifest.
	 * @return Saved upload.
	 */
	public Map<String, Object> save(boolean isWithComponent) {
		Map<String, Object> saved = new LinkedHashMap<>();
		saved.put("Type", this.type);
		saved.putAll(new java.util.TreeMap<>(this.settings));
		if (isWithComponent && (this.component != null)) {
			saved.put("Component", this.component);
		}
		return saved;
	}

	/**
	 * Loads a saved upload.
	 *
	 * @param saved            Saved by {@link #save(boolean)}.
	 * @param defaultComponent Component when the saved upload names none.
	 * @return {@link Upload}.
	 */
	public static Upload load(Map<String, Object> saved, String defaultComponent) {
		Map<String, Object> settings = new LinkedHashMap<>(saved);
		String type = (String) settings.remove("Type");
		Object component = settings.remove("Component");
		return new Upload(type, settings, (component instanceof String) ? (String) component : defaultComponent);
	}

	@Override
	public boolean equals(Object other) {
		if (!(other instanceof Upload)) {
			return false;
		}
		Upload upload = (Upload) other;
		return this.type.equals(upload.type) && this.settings.equals(upload.settings)
				&& java.util.Objects.equals(this.component, upload.component);
	}

	@Override
	public int hashCode() {
		return java.util.Objects.hash(this.type, this.settings, this.component);
	}

}
