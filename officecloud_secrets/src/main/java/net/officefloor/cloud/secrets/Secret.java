package net.officefloor.cloud.secrets;

/**
 * <p>
 * A secret value.
 * <p>
 * The value is only available through {@link #reveal()}. It never appears in
 * {@link #toString()}, so a secret logged by mistake does not leak.
 *
 * @author Daniel Sagenschneider
 */
public final class Secret {

	/**
	 * Name of the secret.
	 */
	private final String name;

	/**
	 * Value of the secret.
	 */
	private final String value;

	/**
	 * Instantiate.
	 *
	 * @param name  Name of the secret.
	 * @param value Value of the secret.
	 */
	public Secret(String name, String value) {
		this.name = name;
		this.value = value;
	}

	/**
	 * Obtains the name of the secret.
	 *
	 * @return Name of the secret.
	 */
	public String getName() {
		return this.name;
	}

	/**
	 * Reveals the secret value. Only call where the value is used, and never log
	 * it.
	 *
	 * @return Secret value.
	 */
	public String reveal() {
		return this.value;
	}

	/*
	 * ==================== Object ====================
	 */

	@Override
	public String toString() {
		return "Secret[" + this.name + "=****]";
	}

}
