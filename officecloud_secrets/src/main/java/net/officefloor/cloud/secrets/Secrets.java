package net.officefloor.cloud.secrets;

/**
 * <p>
 * Provides secrets, such as passwords and keys.
 * <p>
 * Inject into OfficeFloor functions as a managed object, provided by
 * {@link SecretsManagedObjectSource}.
 *
 * @author Daniel Sagenschneider
 */
public interface Secrets {

	/**
	 * Obtains the secret.
	 *
	 * @param name Name of the secret.
	 * @return {@link Secret}.
	 * @throws SecretNotFoundException If no secret by the name.
	 */
	Secret getSecret(String name) throws SecretNotFoundException;

}
