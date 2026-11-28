package net.officefloor.cloud.dynamodb;

import java.util.Optional;
import java.util.function.Supplier;

import net.officefloor.cloud.cloudformation.AwsDeployment;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Connects to DynamoDB.
 *
 * @author Daniel Sagenschneider
 */
public class DynamoDbConnect {

	/**
	 * Override of the {@link DynamoDbClient} factory, for testing.
	 */
	private static final ThreadLocal<Supplier<DynamoDbClient>> factoryOverride = new ThreadLocal<>();

	/**
	 * <p>
	 * Overrides how the {@link DynamoDbClient} is created, for the current thread.
	 * <p>
	 * This is for testing, such as connecting to AWS Emulator.
	 *
	 * @param factory Factory for the {@link DynamoDbClient}. <code>null</code> to clear
	 *                the override.
	 */
	public static void setDynamoDbClientFactory(Supplier<DynamoDbClient> factory) {
		if (factory != null) {
			factoryOverride.set(factory);
		} else {
			factoryOverride.remove();
		}
	}

	/**
	 * Obtains the factory for the {@link DynamoDbClient}.
	 *
	 * @return Factory for the {@link DynamoDbClient}.
	 */
	public static Supplier<DynamoDbClient> getDynamoDbClientFactory() {
		Supplier<DynamoDbClient> factory = factoryOverride.get();
		if (factory != null) {
			return factory;
		}

		// Compiling for a deployment, such as AWS Emulator in tests
		Optional<AwsDeployment> deployment = AwsDeployment.getCurrent();
		if (deployment.isPresent()) {
			AwsDeployment current = deployment.get();
			return () -> current.configure(DynamoDbClient.builder()).build();
		}

		// Default uses the standard AWS region and credential chain
		return () -> DynamoDbClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build();
	}

	/**
	 * All access via static methods.
	 */
	private DynamoDbConnect() {
	}

}
