package net.officefloor.cloud.secrets;

import java.util.function.Supplier;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.ssm.SsmClient;

/**
 * Connects to Parameter Store.
 *
 * @author Daniel Sagenschneider
 */
public class SecretsConnect {

	/**
	 * Override of the {@link SsmClient} factory, for testing.
	 */
	private static final ThreadLocal<Supplier<SsmClient>> factoryOverride = new ThreadLocal<>();

	/**
	 * <p>
	 * Overrides how the {@link SsmClient} is created, for the current thread.
	 * <p>
	 * This is for testing, such as connecting to AWS Emulator.
	 *
	 * @param factory Factory for the {@link SsmClient}. <code>null</code> to clear
	 *                the override.
	 */
	public static void setSsmClientFactory(Supplier<SsmClient> factory) {
		if (factory != null) {
			factoryOverride.set(factory);
		} else {
			factoryOverride.remove();
		}
	}

	/**
	 * Obtains the factory for the {@link SsmClient}.
	 *
	 * @return Factory for the {@link SsmClient}.
	 */
	public static Supplier<SsmClient> getSsmClientFactory() {
		Supplier<SsmClient> factory = factoryOverride.get();
		if (factory != null) {
			return factory;
		}

		// Default uses the standard AWS region and credential chain
		return () -> SsmClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build();
	}

	/**
	 * All access via static methods.
	 */
	private SecretsConnect() {
	}

}
