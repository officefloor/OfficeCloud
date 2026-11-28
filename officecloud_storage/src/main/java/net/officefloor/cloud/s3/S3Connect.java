package net.officefloor.cloud.s3;

import java.util.Optional;
import java.util.function.Function;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.S3ServiceClientConfiguration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Connects to S3, for the deployment compiled for, such as AWS Emulator in
 * tests, or AWS as normal.
 *
 * @author Daniel Sagenschneider
 */
public class S3Connect {

	/**
	 * Connection to S3: the client, and the presigner for browser addresses.
	 */
	public static class Connection implements AutoCloseable {

		private final S3Client client;

		private final S3Presigner presigner;

		private Connection(S3Client client, S3Presigner presigner) {
			this.client = client;
			this.presigner = presigner;
		}

		public S3Client getClient() {
			return this.client;
		}

		public S3Presigner getPresigner() {
			return this.presigner;
		}

		@Override
		public void close() {
			try {
				this.presigner.close();
			} finally {
				this.client.close();
			}
		}
	}

	/**
	 * Connects to S3.
	 *
	 * @param deployment {@link AwsDeployment} compiled for. May be
	 *                   <code>null</code> for AWS as normal.
	 * @return {@link Connection}.
	 */
	public static Connection connect(AwsDeployment deployment) {
		return connect(deployment, System::getenv);
	}

	/**
	 * Obtains the endpoint given to the AWS SDK by environment variable, as for a
	 * Lambda function tested against AWS Emulator.
	 *
	 * @param environment Reads an environment variable.
	 * @return Endpoint, or <code>null</code> for AWS as normal.
	 */
	static java.net.URI environmentEndpoint(Function<String, String> environment) {
		for (String name : new String[] { "AWS_ENDPOINT_URL_S3", "AWS_ENDPOINT_URL" }) {
			String value = environment.apply(name);
			if ((value != null) && !value.isBlank()) {
				return java.net.URI.create(value.trim());
			}
		}
		return null;
	}

	/**
	 * Connects to S3.
	 *
	 * @param deployment  {@link AwsDeployment} compiled for. May be
	 *                    <code>null</code> for AWS as normal.
	 * @param environment Reads an environment variable.
	 * @return {@link Connection}.
	 */
	static Connection connect(AwsDeployment deployment, Function<String, String> environment) {
		if (deployment == null) {

			// An endpoint other than AWS, such as AWS Emulator, uses path style, as
			// bucket host names only resolve on AWS
			java.net.URI endpoint = environmentEndpoint(environment);
			if (endpoint == null) {
				return new Connection(S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build(),
						S3Presigner.create());
			}
			S3Client client = S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder())
					.endpointOverride(endpoint).forcePathStyle(true).build();
			S3ServiceClientConfiguration configuration = client.serviceClientConfiguration();
			S3Presigner presigner = S3Presigner.builder().region(configuration.region())
					.credentialsProvider(configuration.credentialsProvider()).endpointOverride(endpoint)
					.serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build()).build();
			return new Connection(client, presigner);
		}

		// An endpoint other than AWS, such as AWS Emulator, uses path style
		boolean isPathStyle = deployment.getEndpoint().isPresent();
		S3Client client = deployment.configure(S3Client.builder().forcePathStyle(isPathStyle)).build();
		S3ServiceClientConfiguration configuration = client.serviceClientConfiguration();
		S3Presigner.Builder presigner = S3Presigner.builder().region(configuration.region())
				.credentialsProvider(configuration.credentialsProvider())
				.serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(isPathStyle).build());
		Optional<java.net.URI> endpoint = configuration.endpointOverride();
		endpoint.ifPresent(presigner::endpointOverride);
		return new Connection(client, presigner.build());
	}

	/**
	 * All access via static methods.
	 */
	private S3Connect() {
	}

}
