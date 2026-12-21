package net.officefloor.cloud.cloudformation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * <p>
 * Work to do once the stack exists, saved as data: its type and settings. The
 * {@link AfterDeploymentType} of the module owning the type runs it.
 * <p>
 * Being data, it is written into a component's definition and the
 * deployment's manifest, so the deployer can run it from the application's
 * files.
 *
 * @author Daniel Sagenschneider
 */
public final class AfterDeploymentWork {

	private final String id;

	private final String type;

	private final Map<String, Object> settings;

	private final String component;

	/**
	 * Instantiate.
	 *
	 * @param id        Id, so the same work is not added twice.
	 * @param type      Type, run by the {@link AfterDeploymentType} of that type.
	 * @param settings  Settings: text, numbers, true or false, and lists and maps
	 *                  of these.
	 * @param component Component describing the work. May be <code>null</code>.
	 * @throws IllegalArgumentException If the settings are not data.
	 */
	public AfterDeploymentWork(String id, String type, Map<String, Object> settings, String component)
			throws IllegalArgumentException {
		if ((id == null) || id.isBlank()) {
			throw new IllegalArgumentException("After deployment work needs an id");
		}
		if ((type == null) || !type.matches("[a-z][a-z0-9-]*")) {
			throw new IllegalArgumentException("After deployment work " + id + " has an invalid type " + type);
		}
		this.id = id;
		this.type = type;
		@SuppressWarnings("unchecked")
		Map<String, Object> copied = (Map<String, Object>) copy("after deployment work " + id,
				(settings == null) ? Map.of() : settings);
		this.settings = copied;
		this.component = component;
	}

	/**
	 * Copies the settings, so they cannot change, checking they are data.
	 */
	static Object copy(String what, Object value) {
		if ((value instanceof String) || (value instanceof Number) || (value instanceof Boolean)) {
			return value;
		}
		if (value instanceof Map) {
			Map<String, Object> copy = new LinkedHashMap<>();
			for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
				if (!(entry.getKey() instanceof String)) {
					throw new IllegalArgumentException("Settings of " + what + " need text keys");
				}
				copy.put((String) entry.getKey(), copy(what, entry.getValue()));
			}
			return Collections.unmodifiableMap(copy);
		}
		if (value instanceof Collection) {
			List<Object> copy = new ArrayList<>();
			for (Object item : (Collection<?>) value) {
				copy.add(copy(what, item));
			}
			return Collections.unmodifiableList(copy);
		}
		throw new IllegalArgumentException("Settings of " + what
				+ " must be text, numbers, true or false, lists or maps, not "
				+ ((value == null) ? "null" : value.getClass().getName()));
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
	 * Obtains the component describing the work.
	 *
	 * @return Component, or <code>null</code>.
	 */
	public String getComponent() {
		return this.component;
	}

	/**
	 * Saves the work, as written into a definition or manifest.
	 *
	 * @return Saved work.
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
	 * Loads saved work.
	 *
	 * @param saved            Saved by {@link #save()}.
	 * @param defaultComponent Component when the saved work names none.
	 * @return {@link AfterDeploymentWork}.
	 */
	@SuppressWarnings("unchecked")
	public static AfterDeploymentWork load(Map<String, Object> saved, String defaultComponent) {
		Object component = saved.get("Component");
		return new AfterDeploymentWork((String) saved.get("Id"), (String) saved.get("Type"),
				(Map<String, Object>) saved.getOrDefault("Settings", Map.of()),
				(component instanceof String) ? (String) component : defaultComponent);
	}

	/**
	 * Does the work, with the {@link AfterDeploymentType} of its type.
	 *
	 * @param context {@link AfterDeploymentContext}.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public void run(AfterDeploymentContext context) throws Exception {
		find(this.type, this.id).run(this.settings, context);
	}

	/**
	 * Obtains what the work asks of the person deploying.
	 *
	 * @param deployed {@link AfterDeploymentContext} of what is already
	 *                 deployed, or <code>null</code> if not yet deployed.
	 * @return {@link AfterDeploymentAsk} instances.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public List<AfterDeploymentAsk> getAsks(AfterDeploymentContext deployed) throws Exception {
		return find(this.type, this.id).getAsks(this.settings, deployed);
	}

	/**
	 * Reads what the work keeps in AWS, only reading.
	 *
	 * @param deployed {@link AfterDeploymentContext} of what is deployed.
	 * @return What is kept, or <code>null</code> when the work keeps nothing to
	 *         read.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public Map<String, Object> read(AfterDeploymentContext deployed) throws Exception {
		return find(this.type, this.id).read(this.settings, deployed);
	}

	/**
	 * Indicates whether the work keeps people with no administrator among them.
	 *
	 * @param deployed {@link AfterDeploymentContext} of what is deployed.
	 * @return <code>true</code> if an administrator is needed,
	 *         <code>false</code> if not, or <code>null</code> when it keeps no
	 *         people.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public Boolean isAdministratorNeeded(AfterDeploymentContext deployed) throws Exception {
		return find(this.type, this.id).isAdministratorNeeded(this.settings, deployed);
	}

	/**
	 * Indicates whether the work runs before the stacks are deployed.
	 *
	 * @param deployed {@link AfterDeploymentContext} of what is already
	 *                 deployed, or <code>null</code> if not yet deployed, when
	 *                 the work always runs after the stacks.
	 * @return <code>true</code> to run before the stacks.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public boolean isBeforeStacks(AfterDeploymentContext deployed) throws Exception {
		return (deployed != null) && find(this.type, this.id).isBeforeStacks(this.settings, deployed);
	}

	/**
	 * Creates this work with further settings, such as to run it again for
	 * another purpose.
	 *
	 * @param further Settings added, replacing any of the same name.
	 * @return {@link AfterDeploymentWork} with the further settings.
	 */
	public AfterDeploymentWork with(Map<String, Object> further) {
		Map<String, Object> settings = new LinkedHashMap<>(this.settings);
		settings.putAll(further);
		return new AfterDeploymentWork(this.id, this.type, settings, this.component);
	}

	/**
	 * Finds the {@link AfterDeploymentType} of a type, from the modules on the
	 * class path.
	 */
	private static AfterDeploymentType find(String type, String id) {
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = AfterDeploymentWork.class.getClassLoader();
		}
		for (ClassLoader candidate : new ClassLoader[] { loader, AfterDeploymentWork.class.getClassLoader() }) {
			for (AfterDeploymentType found : ServiceLoader.load(AfterDeploymentType.class, candidate)) {
				if (type.equals(found.getType())) {
					return found;
				}
			}
		}
		throw new IllegalStateException("No module provides after deployment work of type " + type + ", for " + id
				+ ". Add the module that described it to the deployer's class path");
	}

	@Override
	public boolean equals(Object other) {
		if (!(other instanceof AfterDeploymentWork)) {
			return false;
		}
		AfterDeploymentWork work = (AfterDeploymentWork) other;
		return this.id.equals(work.id) && this.type.equals(work.type) && this.settings.equals(work.settings);
	}

	@Override
	public int hashCode() {
		return this.id.hashCode();
	}

	@Override
	public String toString() {
		return "AfterDeploymentWork " + this.id + " of type " + this.type;
	}

}
