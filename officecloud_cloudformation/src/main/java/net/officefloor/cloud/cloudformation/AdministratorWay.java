package net.officefloor.cloud.cloudformation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * <p>
 * A way the live application's first administrator, or another, is made, as
 * data, declared by the part that signs people in. So OfficeBuild offers each
 * the application has, knowing none itself.
 * <p>
 * Either the page shows the fields of its work after deployment, its asks, such
 * as a user name and password, or, with a sign in path, the person signs in to
 * the live application in the web window, and the user found signed in by its
 * session is given to the work as {@link #SIGNED_IN_ANSWER}.
 *
 * @author Daniel Sagenschneider
 */
public final class AdministratorWay {

	/**
	 * Answer giving the work the user name of the person found signed in.
	 */
	public static final String SIGNED_IN_ANSWER = "administrator.signedIn";

	private final String id;

	private final String label;

	private final String signInPath;

	private final String work;

	private final Map<String, Object> settings;

	private final String component;

	/**
	 * Instantiate.
	 *
	 * @param id         Id, such as <code>google</code>.
	 * @param label      What the person reads, such as <code>Google</code>.
	 * @param signInPath Path of the live application to sign in at in the web
	 *                   window, or <code>null</code> for fields on the page.
	 * @param work       Type of the work after deployment making the
	 *                   administrator.
	 * @param settings   Settings given the work, over its own.
	 * @param component  Component declaring it, or <code>null</code>.
	 * @throws IllegalArgumentException If not valid.
	 */
	public AdministratorWay(String id, String label, String signInPath, String work, Map<String, Object> settings,
			String component) throws IllegalArgumentException {
		if ((id == null) || !id.matches("[a-z][a-z0-9-]*")) {
			throw new IllegalArgumentException("An administrator's way has an invalid id " + id);
		}
		if ((label == null) || label.isBlank()) {
			throw new IllegalArgumentException("Administrator's way " + id + " needs a label");
		}
		if ((signInPath != null) && (!signInPath.startsWith("/") || signInPath.contains(".."))) {
			throw new IllegalArgumentException("Administrator's way " + id + " has an invalid path " + signInPath);
		}
		if ((work == null) || work.isBlank()) {
			throw new IllegalArgumentException("Administrator's way " + id + " needs its work");
		}
		this.id = id;
		this.label = label;
		this.signInPath = signInPath;
		this.work = work;
		@SuppressWarnings("unchecked")
		Map<String, Object> copied = (Map<String, Object>) AfterDeploymentWork.copy("administrator's way " + id,
				(settings == null) ? Map.of() : settings);
		this.settings = copied;
		this.component = component;
	}

	public String getId() {
		return this.id;
	}

	public String getLabel() {
		return this.label;
	}

	/**
	 * Obtains the path to sign in at in the web window.
	 *
	 * @return Path, or <code>null</code> when made from fields on the page.
	 */
	public String getSignInPath() {
		return this.signInPath;
	}

	public String getWork() {
		return this.work;
	}

	public Map<String, Object> getSettings() {
		return this.settings;
	}

	public String getComponent() {
		return this.component;
	}

	/**
	 * Saves it as data.
	 *
	 * @return Data.
	 */
	public Map<String, Object> save() {
		Map<String, Object> saved = new LinkedHashMap<>();
		saved.put("Id", this.id);
		saved.put("Label", this.label);
		if (this.signInPath != null) {
			saved.put("SignInPath", this.signInPath);
		}
		saved.put("Work", this.work);
		saved.put("Settings", this.settings);
		if (this.component != null) {
			saved.put("Component", this.component);
		}
		return saved;
	}

	/**
	 * Loads it from data.
	 *
	 * @param saved            Data.
	 * @param defaultComponent Component when the data names none.
	 * @return {@link AdministratorWay}.
	 */
	@SuppressWarnings("unchecked")
	public static AdministratorWay load(Map<String, Object> saved, String defaultComponent) {
		Object component = saved.get("Component");
		return new AdministratorWay((String) saved.get("Id"), (String) saved.get("Label"),
				(String) saved.get("SignInPath"), (String) saved.get("Work"),
				(Map<String, Object>) saved.getOrDefault("Settings", Map.of()),
				(component instanceof String) ? (String) component : defaultComponent);
	}

	@Override
	public boolean equals(Object other) {
		return (other instanceof AdministratorWay way) && this.id.equals(way.id) && this.label.equals(way.label)
				&& Objects.equals(this.signInPath, way.signInPath) && this.work.equals(way.work)
				&& this.settings.equals(way.settings) && Objects.equals(this.component, way.component);
	}

	@Override
	public int hashCode() {
		return Objects.hash(this.id, this.label, this.signInPath, this.work, this.settings, this.component);
	}

}
