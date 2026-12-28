package net.officefloor.cloud.ses;

import java.net.URI;
import java.util.Optional;
import java.util.function.Supplier;

import net.officefloor.cloud.cloudformation.AwsDeployment;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.SesV2ClientBuilder;

/**
 * Connects to SES.
 *
 * @author Daniel Sagenschneider
 */
public class SesConnect {

	/**
	 * Environment variable giving the address of what stands in for SES, set
	 * only when run locally.
	 */
	public static final String LOCAL_VARIABLE = "OFFICECLOUD_LOCAL_SES";

	/**
	 * Override of the {@link SesV2Client} factory, for testing.
	 */
	private static final ThreadLocal<Supplier<SesV2Client>> factoryOverride = new ThreadLocal<>();

	/**
	 * <p>
	 * Overrides how the {@link SesV2Client} is created, for the current thread.
	 * <p>
	 * This is for testing, such as connecting to AWS Emulator.
	 *
	 * @param factory Factory for the {@link SesV2Client}. <code>null</code> to clear
	 *                the override.
	 */
	public static void setSesClientFactory(Supplier<SesV2Client> factory) {
		if (factory != null) {
			factoryOverride.set(factory);
		} else {
			factoryOverride.remove();
		}
	}

	/**
	 * Obtains the factory for the {@link SesV2Client}.
	 *
	 * @return Factory for the {@link SesV2Client}.
	 */
	public static Supplier<SesV2Client> getSesClientFactory() {
		Supplier<SesV2Client> factory = factoryOverride.get();
		if (factory != null) {
			return factory;
		}

		// Compiling for a deployment, such as AWS Emulator in tests
		Optional<AwsDeployment> deployment = AwsDeployment.getCurrent();
		if (deployment.isPresent()) {
			AwsDeployment current = deployment.get();
			return () -> current.configure(SesV2Client.builder()).build();
		}

		// Default uses the standard AWS region and credential chain
		return () -> local(SesV2Client.builder(), System.getenv(LOCAL_VARIABLE))
				.httpClientBuilder(UrlConnectionHttpClient.builder()).build();
	}

	/**
	 * Points the client at what stands in for SES, when run locally.
	 *
	 * @param builder Builder of the client.
	 * @param address Address of the stand in. <code>null</code> once deployed.
	 * @return The same builder.
	 */
	static SesV2ClientBuilder local(SesV2ClientBuilder builder, String address) {
		return ((address == null) || address.isBlank()) ? builder : builder.endpointOverride(URI.create(address));
	}

	/**
	 * All access via static methods.
	 */
	private SesConnect() {
	}

}
