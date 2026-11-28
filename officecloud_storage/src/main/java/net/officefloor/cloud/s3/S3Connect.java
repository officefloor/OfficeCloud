package net.officefloor.cloud.s3;

import java.util.Optional;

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
		if (deployment == null) {
			return new Connection(S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder()).build(),
					S3Presigner.create());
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
