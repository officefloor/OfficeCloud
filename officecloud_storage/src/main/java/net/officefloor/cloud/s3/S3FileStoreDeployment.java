package net.officefloor.cloud.s3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * <p>
 * Describes the S3 bucket for a {@link net.officefloor.cloud.storage.FileStore}
 * in the {@link CloudFormationTemplate}.
 * <p>
 * The bucket is private: all public access is blocked, objects belong to the
 * bucket, and requests without TLS are refused. Objects are encrypted with S3's
 * own keys, which cost nothing. Uploads left unfinished are removed after 7
 * days, so they cost nothing. When the application's origins are given, the
 * browser may upload and download directly from them, set once the bucket
 * exists.
 *
 * @author Daniel Sagenschneider
 */
public class S3FileStoreDeployment {

	/**
	 * Obtains the setting holding the bucket's name, which the stack creates.
	 *
	 * @param bucket Logical name of the bucket.
	 * @return Name of the setting.
	 */
	public static String bucketSetting(String bucket) {
		return "officecloud.storage." + bucket + ".bucket";
	}

	/**
	 * Describes the bucket.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param bucket   Logical name of the bucket, such as <code>files</code>.
	 * @param origins  Origins of the application, such as
	 *                 <code>https://app.example.com</code>, for the browser to
	 *                 upload and download directly. Empty if none.
	 */
	public static void describe(CloudFormationTemplate template, String bucket, List<String> origins) {
		String id = CloudFormationTemplate.logicalId("Bucket", bucket);

		// Private, encrypted bucket that tidies unfinished uploads
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("PublicAccessBlockConfiguration", Map.of("BlockPublicAcls", true, "BlockPublicPolicy", true,
				"IgnorePublicAcls", true, "RestrictPublicBuckets", true));
		properties.put("OwnershipControls", Map.of("Rules", List.of(Map.of("ObjectOwnership", "BucketOwnerEnforced"))));
		properties.put("BucketEncryption", Map.of("ServerSideEncryptionConfiguration",
				List.of(Map.of("ServerSideEncryptionByDefault", Map.of("SSEAlgorithm", "AES256")))));
		properties.put("LifecycleConfiguration", Map.of("Rules", List.of(Map.of("Id", "abort-unfinished-uploads",
				"Status", "Enabled", "AbortIncompleteMultipartUpload", Map.of("DaysAfterInitiation", 7)))));
		template.addResource(id, "AWS::S3::Bucket", properties);

		// Browser access from the application's origins, applied once the bucket
		// exists, as AWS Emulator's CloudFormation does not apply it from the
		// template, and the S3 API works the same on AWS
		if (!origins.isEmpty()) {
			List<String> allowed = List.copyOf(origins);
			template.afterDeployment("s3-cors:" + bucket, (context) -> {
				String bucketName = context.getSetting(bucketSetting(bucket));
				try (S3Client s3 = context.configure(S3Client.builder()
						.httpClientBuilder(UrlConnectionHttpClient.builder())
						.forcePathStyle(context.getEndpoint().isPresent())).build()) {
					s3.putBucketCors((request) -> request.bucket(bucketName)
							.corsConfiguration((cors) -> cors.corsRules((rule) -> rule.allowedMethods("GET", "PUT")
									.allowedOrigins(allowed).allowedHeaders("Content-Type").maxAgeSeconds(3000))));
				}
			});
		}

		// Refuse requests without TLS
		template.addResource(id + "Policy", "AWS::S3::BucketPolicy", Map.of("Bucket", CloudFormationTemplate.ref(id),
				"PolicyDocument",
				Map.of("Version", "2012-10-17", "Statement",
						List.of(Map.of("Sid", "TlsOnly", "Effect", "Deny", "Principal", "*", "Action", "s3:*",
								"Resource",
								List.of(CloudFormationTemplate.getAtt(id, "Arn"),
										CloudFormationTemplate.sub("${" + id + ".Arn}/*")),
								"Condition", Map.of("Bool", Map.of("aws:SecureTransport", "false")))))));

		// Running application's bucket name, and its least access
		template.setting(bucketSetting(bucket), CloudFormationTemplate.ref(id));
		template.allow(List.of("s3:GetObject", "s3:PutObject", "s3:DeleteObject"),
				CloudFormationTemplate.sub("${" + id + ".Arn}/*"));
		template.allow(List.of("s3:ListBucket"), CloudFormationTemplate.getAtt(id, "Arn"));
	}

	/**
	 * All access is static.
	 */
	private S3FileStoreDeployment() {
	}

}
