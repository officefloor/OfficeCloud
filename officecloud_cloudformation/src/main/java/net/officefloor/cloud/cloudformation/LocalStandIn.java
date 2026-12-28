package net.officefloor.cloud.cloudformation;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * <p>
 * A stand in a part needs when the application runs locally, for a service AWS
 * Emulator does not serve, saved as data: its type and settings. The
 * {@link LocalStandInType} of the module owning the type starts it.
 * <p>
 * Being data, it is written into a component's definition and the
 * deployment's manifest, so a tool running the application from its files can
 * start it. A stand in is never deployed to AWS.
 *
 * @author Daniel Sagenschneider
 */
public final class LocalStandIn {

	private final String id;

	private final String type;

	private final Map<String, Object> settings;

	private final String component;

	/**
	 * Instantiate.
	 *
	 * @param id        Id, so the same stand in is not added twice.
	 * @param type      Type, started by the {@link LocalStandInType} of that type.
	 * @param settings  Settings: text, numbers, true or false, and lists and maps
	 *                  of these.
	 * @param component Component describing the stand in. May be <code>null</code>.
	 * @throws IllegalArgumentException If the settings are not data.
	 */
	public LocalStandIn(String id, String type, Map<String, Object> settings, String component)
			throws IllegalArgumentException {
		if ((id == null) || id.isBlank()) {
			throw new IllegalArgumentException("A stand in needs an id");
		}
		if ((type == null) || !type.matches("[a-z][a-z0-9-]*")) {
			throw new IllegalArgumentException("Stand in " + id + " has an invalid type " + type);
		}
		this.id = id;
		this.type = type;
		@SuppressWarnings("unchecked")
		Map<String, Object> copied = (Map<String, Object>) AfterDeploymentWork.copy("stand in " + id,
				(settings == null) ? Map.of() : settings);
		this.settings = copied;
		this.component = component;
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
	 * Obtains the component describing the stand in.
	 *
	 * @return Component, or <code>null</code>.
	 */
	public String getComponent() {
		return this.component;
	}

	/**
	 * Saves the stand in, as written into a definition or manifest.
	 *
	 * @return Saved stand in.
	 */
	public Map<String, Object> save() {
		Map<String, Object> saved = new LinkedHashMap<>();
		saved.put("Id", this.id);
		saved.put("Type", this.type);
		saved.put("Settings", this.settings);
		if (this.component != null) {
			saved.put("Component", this.component);
		}
		return saved;
	}

	/**
	 * Loads a saved stand in.
	 *
	 * @param saved            Saved by {@link #save()}.
	 * @param defaultComponent Component when the saved stand in names none.
	 * @return {@link LocalStandIn}.
	 */
	@SuppressWarnings("unchecked")
	public static LocalStandIn load(Map<String, Object> saved, String defaultComponent) {
		Object component = saved.get("Component");
		return new LocalStandIn((String) saved.get("Id"), (String) saved.get("Type"),
				(Map<String, Object>) saved.getOrDefault("Settings", Map.of()),
				(component instanceof String) ? (String) component : defaultComponent);
	}

	/**
	 * Starts the stand in, with the {@link LocalStandInType} of its type.
	 *
	 * @param seed    The application's seed folder.
	 * @param context {@link AfterDeploymentContext} of what was deployed.
	 * @return {@link LocalStandInType.Started}.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public LocalStandInType.Started start(Path seed, AfterDeploymentContext context) throws Exception {
		return find(this.type, this.id).start(this.settings, seed, context);
	}

	/**
	 * Finds the {@link LocalStandInType} of a type, from the modules on the class
	 * path.
	 */
	private static LocalStandInType find(String type, String id) {
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = LocalStandIn.class.getClassLoader();
		}
		for (ClassLoader candidate : new ClassLoader[] { loader, LocalStandIn.class.getClassLoader() }) {
			for (LocalStandInType found : ServiceLoader.load(LocalStandInType.class, candidate)) {
				if (type.equals(found.getType())) {
					return found;
				}
			}
		}
		throw new IllegalStateException("No module starts stand in " + id + " of type " + type);
	}

}
