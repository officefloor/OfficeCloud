package net.officefloor.cloud.s3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.AfterDeploymentType;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.ContentSecurityPolicy;
import net.officefloor.cloud.cloudformation.FrontDoor;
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
 * days, so they cost nothing. The browser may upload and download directly
 * from the application's origins, set once the bucket exists. The front end's
 * content security policy allows the bucket's own addresses, so pages can
 * reach it.
 *
 * @author Daniel Sagenschneider
 */
public class S3FileStoreDeployment {

	/**
	 * Directives of the content security policy that allow the bucket: uploads
	 * and reads by script, images, and audio or video.
	 */
	public static final List<String> CONTENT_SECURITY_POLICY_DIRECTIVES = List.of("connect-src", "img-src",
			"media-src");

	/**
	 * Attributes of the bucket giving its addresses. The AWS SDK signs addresses
	 * for <code>bucket.s3.amazonaws.com</code> in <code>us-east-1</code>, and for
	 * <code>bucket.s3.&lt;region&gt;.amazonaws.com</code> elsewhere.
	 */
	private static final List<String> ADDRESS_ATTRIBUTES = List.of("DomainName", "RegionalDomainName");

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
		template.afterDeployment("s3-cors:" + bucket, Cors.TYPE,
				Map.of(Cors.BUCKET, bucket, Cors.ORIGINS, List.copyOf(origins)));

		// Pages may reach this bucket, and only this bucket, at its addresses
		ContentSecurityPolicy policy = ContentSecurityPolicy.of(template);
		for (String attribute : ADDRESS_ATTRIBUTES) {
			Map<String, Object> source = CloudFormationTemplate.sub("https://${" + id + "." + attribute + "}");
			for (String directive : CONTENT_SECURITY_POLICY_DIRECTIVES) {
				policy.allow(directive, source);
			}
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

		// Files to try the application with locally, and what a save keeps
		FilesSeedType.describe(template, bucket);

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

	/**
	 * Lets the browser upload and download directly from the application's
	 * origins, once the bucket exists: those given, and the application's
	 * address behind CloudFront once the deployer gives it. AWS Emulator's
	 * CloudFormation does not apply CORS from the template, and the S3 API works
	 * the same on AWS.
	 */
	public static class Cors implements AfterDeploymentType {

		/**
		 * Type of the work.
		 */
		public static final String TYPE = "s3-cors";

		/**
		 * Setting of the logical name of the bucket.
		 */
		public static final String BUCKET = "Bucket";

		/**
		 * Setting of the origins allowed.
		 */
		public static final String ORIGINS = "Origins";

		@Override
		public String getType() {
			return TYPE;
		}

		@Override
		@SuppressWarnings("unchecked")
		public void run(Map<String, Object> settings, AfterDeploymentContext context) throws Exception {
			String bucketName = context.getSetting(bucketSetting((String) settings.get(BUCKET)));
			List<String> allowed = new java.util.ArrayList<>((List<String>) settings.get(ORIGINS));
			String origin;
			try {
				origin = context.getSetting(FrontDoor.ORIGIN_SETTING);
			} catch (RuntimeException ex) {
				origin = null; // not behind CloudFront
			}
			if ((origin != null) && !FrontDoor.UNKNOWN_ORIGIN.equals(origin) && !allowed.contains(origin)) {
				allowed.add(origin);
			}
			if (allowed.isEmpty()) {
				return; // no browser access
			}
			try (S3Client s3 = context.configure(S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder())
					.forcePathStyle(context.getEndpoint().isPresent())).build()) {
				s3.putBucketCors((request) -> request.bucket(bucketName)
						.corsConfiguration((cors) -> cors.corsRules((rule) -> rule.allowedMethods("GET", "PUT")
								.allowedOrigins(allowed).allowedHeaders("Content-Type").maxAgeSeconds(3000))));
			}
		}
	}

}
