package net.officefloor.cloud.cloudformation;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * <p>
 * Where the application signs a person in with a user name and password, saved
 * as data: the path of its endpoint, taking
 * <code>{"username","password"}</code> as JSON, and answering with the session
 * as a cookie.
 * <p>
 * Being data, it is written into a component's definition and the
 * deployment's manifest, so a tool running the application locally can sign
 * in a seed user by their name, as when attacking it before a release, without
 * the AI ever handling a password. Nothing of it runs on AWS.
 *
 * @author Daniel Sagenschneider
 */
public final class SignIn {

	private final String id;

	private final String path;

	private final String component;

	/**
	 * Instantiate.
	 *
	 * @param id        Id, so the same sign in is not added twice.
	 * @param path      Path of the endpoint signing in, such as
	 *                  <code>/api/auth/login</code>.
	 * @param component Component describing the sign in. May be
	 *                  <code>null</code>.
	 * @throws IllegalArgumentException If the id or path is not valid.
	 */
	public SignIn(String id, String path, String component) throws IllegalArgumentException {
		if ((id == null) || id.isBlank()) {
			throw new IllegalArgumentException("A sign in needs an id");
		}
		if ((path == null) || !path.startsWith("/") || path.contains("..") || path.contains("?")) {
			throw new IllegalArgumentException("Sign in " + id + " has an invalid path " + path);
		}
		this.id = id;
		this.path = path;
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
	 * Obtains the path of the endpoint signing in.
	 *
	 * @return Path.
	 */
	public String getPath() {
		return this.path;
	}

	/**
	 * Obtains the component describing the sign in.
	 *
	 * @return Component, or <code>null</code>.
	 */
	public String getComponent() {
		return this.component;
	}

	/**
	 * Saves the sign in, as written into a definition or manifest.
	 *
	 * @return Saved sign in.
	 */
	public Map<String, Object> save() {
		Map<String, Object> saved = new LinkedHashMap<>();
		saved.put("Id", this.id);
		saved.put("Path", this.path);
		if (this.component != null) {
			saved.put("Component", this.component);
		}
		return saved;
	}

	/**
	 * Loads a saved sign in.
	 *
	 * @param saved            Saved by {@link #save()}.
	 * @param defaultComponent Component when the saved sign in names none.
	 * @return {@link SignIn}.
	 */
	public static SignIn load(Map<String, Object> saved, String defaultComponent) {
		Object component = saved.get("Component");
		return new SignIn((String) saved.get("Id"), (String) saved.get("Path"),
				(component instanceof String) ? (String) component : defaultComponent);
	}

	@Override
	public boolean equals(Object other) {
		return (other instanceof SignIn signIn) && this.id.equals(signIn.id) && this.path.equals(signIn.path)
				&& java.util.Objects.equals(this.component, signIn.component);
	}

	@Override
	public int hashCode() {
		return java.util.Objects.hash(this.id, this.path, this.component);
	}

	@Override
	public String toString() {
		return "SignIn " + this.id + " at " + this.path;
	}

}
