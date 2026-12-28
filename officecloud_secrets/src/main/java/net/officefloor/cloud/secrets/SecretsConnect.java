package net.officefloor.cloud.secrets;

import java.util.Optional;
import java.util.function.Supplier;

import net.officefloor.cloud.cloudformation.AwsDeployment;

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
	/**
	 * Parameter Store path given for the current thread, such as by tests.
	 */
	private static final ThreadLocal<String> pathOverride = new ThreadLocal<>();

	/**
	 * Specifies the Parameter Store path of the application's secrets, such as
	 * for tests with no stack giving it.
	 *
	 * @param path Path, with the application's name filled in.
	 *             <code>null</code> to clear.
	 */
	public static void setPath(String path) {
		if (path != null) {
			pathOverride.set(path);
		} else {
			pathOverride.remove();
		}
	}

	/**
	 * Obtains the Parameter Store path given for the current thread.
	 *
	 * @return Path, or <code>null</code> if none given.
	 */
	public static String getPath() {
		return pathOverride.get();
	}

	public static Supplier<SsmClient> getSsmClientFactory() {
		Supplier<SsmClient> factory = factoryOverride.get();
		if (factory != null) {
			return factory;
		}

		// Default uses the standard AWS region and credential chain
		// Compiling for a deployment, such as AWS Emulator in tests
		Optional<AwsDeployment> deployment = AwsDeployment.getCurrent();
		if (deployment.isPresent()) {
			AwsDeployment current = deployment.get();
			return () -> current.configure(SsmClient.builder()).build();
		}
		return () -> SsmClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build();
	}

	/**
	 * All access via static methods.
	 */
	private SecretsConnect() {
	}

}
