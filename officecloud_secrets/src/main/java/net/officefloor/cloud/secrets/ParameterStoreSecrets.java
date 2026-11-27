package net.officefloor.cloud.secrets;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException;
import software.amazon.awssdk.services.ssm.model.ParameterType;

/**
 * <p>
 * {@link Secrets} read from Parameter Store secure strings.
 * <p>
 * Each secret is read once, then held for the life of the application. A
 * changed secret is picked up on restart.
 *
 * @author Daniel Sagenschneider
 */
public class ParameterStoreSecrets implements Secrets {

	/**
	 * Obtains the parameter name for the secret.
	 *
	 * @param path       Path that all secrets are under.
	 * @param secretName Name of the secret.
	 * @return Parameter name.
	 */
	public static String getParameterName(String path, String secretName) {
		if ((path == null) || (path.isEmpty())) {
			return secretName;
		}
		return path.endsWith("/") ? path + secretName : path + "/" + secretName;
	}

	/**
	 * {@link SsmClient}.
	 */
	private final SsmClient ssm;

	/**
	 * Path that all secrets are under.
	 */
	private final String path;

	/**
	 * Secrets already read, by name.
	 */
	private final Map<String, Secret> secrets = new ConcurrentHashMap<>();

	/**
	 * Instantiate.
	 *
	 * @param ssm  {@link SsmClient}.
	 * @param path Path that all secrets are under.
	 */
	public ParameterStoreSecrets(SsmClient ssm, String path) {
		this.ssm = ssm;
		this.path = path;
	}

	/*
	 * ==================== Secrets ====================
	 */

	@Override
	public Secret getSecret(String name) throws SecretNotFoundException {
		return this.secrets.computeIfAbsent(name, (secretName) -> {
			String parameterName = getParameterName(this.path, secretName);
			try {
				var parameter = this.ssm.getParameter((request) -> request.name(parameterName).withDecryption(true))
						.parameter();

				// Only secure strings are secrets
				if (parameter.type() != ParameterType.SECURE_STRING) {
					throw new IllegalStateException(
							"Secret '" + secretName + "' must be a SecureString parameter, but is " + parameter.type());
				}
				return new Secret(secretName, parameter.value());

			} catch (ParameterNotFoundException ex) {
				throw new SecretNotFoundException(secretName);
			}
		});
	}

	/*
	 * ==================== Object ====================
	 */

	@Override
	public String toString() {
		return "ParameterStoreSecrets[" + this.path + "]";
	}

}
