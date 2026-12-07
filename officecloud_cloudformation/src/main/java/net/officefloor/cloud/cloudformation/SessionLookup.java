package net.officefloor.cloud.cloudformation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * <p>
 * Where a part keeps its sessions, saved as data: its type and settings, such
 * as the table holding them. The {@link SessionLookupType} of the module owning
 * the type looks in them, when the application runs locally, for who a request
 * is signed in as.
 * <p>
 * Being data, it is written into a component's definition and the
 * deployment's manifest, so a tool running the application from its files can
 * record who made each request. Nothing of it runs on AWS.
 *
 * @author Daniel Sagenschneider
 */
public final class SessionLookup {

	private final String id;

	private final String type;

	private final Map<String, Object> settings;

	private final String component;

	/**
	 * Instantiate.
	 *
	 * @param id        Id, so the same lookup is not added twice.
	 * @param type      Type, looked in by the {@link SessionLookupType} of that
	 *                  type.
	 * @param settings  Settings: text, numbers, true or false, and lists and maps
	 *                  of these.
	 * @param component Component describing the lookup. May be <code>null</code>.
	 * @throws IllegalArgumentException If the settings are not data.
	 */
	public SessionLookup(String id, String type, Map<String, Object> settings, String component)
			throws IllegalArgumentException {
		if ((id == null) || id.isBlank()) {
			throw new IllegalArgumentException("A session lookup needs an id");
		}
		if ((type == null) || !type.matches("[a-z][a-z0-9-]*")) {
			throw new IllegalArgumentException("Session lookup " + id + " has an invalid type " + type);
		}
		this.id = id;
		this.type = type;
		@SuppressWarnings("unchecked")
		Map<String, Object> copied = (Map<String, Object>) AfterDeploymentWork.copy("session lookup " + id,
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
	 * Obtains the component describing the lookup.
	 *
	 * @return Component, or <code>null</code>.
	 */
	public String getComponent() {
		return this.component;
	}

	/**
	 * Saves the lookup, as written into a definition or manifest.
	 *
	 * @return Saved lookup.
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
	 * Loads a saved lookup.
	 *
	 * @param saved            Saved by {@link #save()}.
	 * @param defaultComponent Component when the saved lookup names none.
	 * @return {@link SessionLookup}.
	 */
	@SuppressWarnings("unchecked")
	public static SessionLookup load(Map<String, Object> saved, String defaultComponent) {
		Object component = saved.get("Component");
		return new SessionLookup((String) saved.get("Id"), (String) saved.get("Type"),
				(Map<String, Object>) saved.getOrDefault("Settings", Map.of()),
				(component instanceof String) ? (String) component : defaultComponent);
	}

	/**
	 * Opens the sessions to look in, with the {@link SessionLookupType} of its
	 * type.
	 *
	 * @param context {@link AfterDeploymentContext} of what was deployed.
	 * @return {@link SessionLookupType.Sessions}.
	 * @throws Exception If fails, or no module provides the type.
	 */
	public SessionLookupType.Sessions open(AfterDeploymentContext context) throws Exception {
		return find(this.type, this.id).open(this.settings, context);
	}

	/**
	 * Finds the {@link SessionLookupType} of a type, from the modules on the
	 * class path.
	 */
	private static SessionLookupType find(String type, String id) {
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = SessionLookup.class.getClassLoader();
		}
		for (ClassLoader candidate : new ClassLoader[] { loader, SessionLookup.class.getClassLoader() }) {
			for (SessionLookupType found : ServiceLoader.load(SessionLookupType.class, candidate)) {
				if (type.equals(found.getType())) {
					return found;
				}
			}
		}
		throw new IllegalStateException("No module looks in sessions " + id + " of type " + type);
	}

	@Override
	public boolean equals(Object other) {
		return (other instanceof SessionLookup lookup) && this.id.equals(lookup.id) && this.type.equals(lookup.type)
				&& this.settings.equals(lookup.settings) && java.util.Objects.equals(this.component, lookup.component);
	}

	@Override
	public int hashCode() {
		return java.util.Objects.hash(this.id, this.type, this.settings, this.component);
	}

}
