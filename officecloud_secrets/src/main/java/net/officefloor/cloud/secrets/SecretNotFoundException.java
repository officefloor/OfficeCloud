package net.officefloor.cloud.secrets;

/**
 * Indicates no secret by the name. The message names the secret, never a value.
 *
 * @author Daniel Sagenschneider
 */
public class SecretNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/**
	 * Name of the secret.
	 */
	private final String secretName;

	/**
	 * Instantiate.
	 *
	 * @param secretName Name of the secret.
	 */
	public SecretNotFoundException(String secretName) {
		super("No secret '" + secretName + "'");
		this.secretName = secretName;
	}

	/**
	 * Obtains the name of the secret.
	 *
	 * @return Name of the secret.
	 */
	public String getSecretName() {
		return this.secretName;
	}

}
