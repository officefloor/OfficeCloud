package net.officefloor.cloud.cloudformation;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * <p>
 * Seed data a part loads when the application runs locally, saved as data:
 * its type and settings. The {@link SeedType} of the module owning the type
 * loads it, from the application's seed folder.
 * <p>
 * Being data, it is written into a component's definition and the
 * deployment's manifest, so a tool running the application from its files can
 * load it. Seed data is never deployed to AWS.
 *
 * @author Daniel Sagenschneider
 */
public final class Seed {

	private final String id;

	private final String type;

	private final Map<String, Object> settings;

	private final String component;

	/**
	 * Instantiate.
	 *
	 * @param id        Id, so the same seed is not added twice.
	 * @param type      Type, loaded by the {@link SeedType} of that type.
	 * @param settings  Settings: text, numbers, true or false, and lists and maps
	 *                  of these.
	 * @param component Component describing the seed. May be <code>null</code>.
	 * @throws IllegalArgumentException If the settings are not data.
	 */
	public Seed(String id, String type, Map<String, Object> settings, String component)
			throws IllegalArgumentException {
		if ((id == null) || id.isBlank()) {
			throw new IllegalArgumentException("A seed needs an id");
		}
		if ((type == null) || !type.matches("[a-z][a-z0-9-]*")) {
			throw new IllegalArgumentException("Seed " + id + " has an invalid type " + type);
		}
		this.id = id;
		this.type = type;
		@SuppressWarnings("unchecked")
		Map<String, Object> copied = (Map<String, Object>) AfterDeploymentWork.copy("seed " + id,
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
	 * Obtains the component describing the seed.
	 *
	 * @return Component, or <code>null</code>.
	 */
	public String getComponent() {
		return this.component;
	}

	/**
	 * Saves the seed, as written into a definition or manifest.
	 *
	 * @return Saved seed.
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
	 * Loads a saved seed.
	 *
	 * @param saved            Saved by {@link #save()}.
	 * @param defaultComponent Component when the saved seed names none.
	 * @return {@link Seed}.
	 */
	@SuppressWarnings("unchecked")
	public static Seed load(Map<String, Object> saved, String defaultComponent) {
		Object component = saved.get("Component");
		return new Seed((String) saved.get("Id"), (String) saved.get("Type"),
				(Map<String, Object>) saved.getOrDefault("Settings", Map.of()),
				(component instanceof String) ? (String) component : defaultComponent);
	}

	/**
	 * Loads the seed data, with the {@link SeedType} of its type.
	 *
	 * @param seed    The application's seed folder.
	 * @param context {@link AfterDeploymentContext} of what was deployed.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public void load(Path seed, AfterDeploymentContext context) throws Exception {
		find(this.type, this.id).load(this.settings, seed, context);
	}

	/**
	 * Saves the data the part holds now, deployed, into a seed folder, with the
	 * {@link SeedType} of its type.
	 *
	 * @param saved   Seed folder to save into.
	 * @param context {@link AfterDeploymentContext} of what is deployed.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public void saveData(Path saved, AfterDeploymentContext context) throws Exception {
		find(this.type, this.id).save(this.settings, saved, context);
	}

	/**
	 * Restores saved data into the part just deployed, with the
	 * {@link SeedType} of its type.
	 *
	 * @param saved   Seed folder saved into.
	 * @param context {@link AfterDeploymentContext} of what was deployed.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public void restoreData(Path saved, AfterDeploymentContext context) throws Exception {
		find(this.type, this.id).restore(this.settings, saved, context);
	}

	/**
	 * Finds the {@link SeedType} of a type, from the modules on the class path.
	 */
	private static SeedType find(String type, String id) {
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = Seed.class.getClassLoader();
		}
		for (ClassLoader candidate : new ClassLoader[] { loader, Seed.class.getClassLoader() }) {
			for (SeedType found : ServiceLoader.load(SeedType.class, candidate)) {
				if (type.equals(found.getType())) {
					return found;
				}
			}
		}
		throw new IllegalStateException("No module loads seed " + id + " of type " + type);
	}

	@Override
	public boolean equals(Object other) {
		return (other instanceof Seed seed) && this.id.equals(seed.id) && this.type.equals(seed.type)
				&& this.settings.equals(seed.settings) && java.util.Objects.equals(this.component, seed.component);
	}

	@Override
	public int hashCode() {
		return java.util.Objects.hash(this.id, this.type, this.settings, this.component);
	}

}
