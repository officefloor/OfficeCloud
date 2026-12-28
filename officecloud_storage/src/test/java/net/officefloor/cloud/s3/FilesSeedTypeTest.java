package net.officefloor.cloud.s3;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.Seed;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Tests the {@link FilesSeedType} against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class FilesSeedTypeTest {

	private static final String BUCKET = "files";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	private static S3Client s3() {
		return emulator.configure(S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder())
				.forcePathStyle(true)).build();
	}

	/**
	 * Context of a bucket, made afresh for each test.
	 */
	private static AfterDeploymentContext context(String bucketName) {
		return new AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				assertEquals(S3FileStoreDeployment.bucketSetting(BUCKET), name);
				return bucketName;
			}

			@Override
			public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
				return emulator.configure(builder);
			}

			@Override
			public Optional<URI> getEndpoint() {
				return Optional.of(emulator.getEndpoint());
			}

			@Override
			public String readSecret(String name) {
				throw new UnsupportedOperationException();
			}

			@Override
			public void writeSecret(String name, String value) {
				throw new UnsupportedOperationException();
			}
		};
	}

	private static String bucket() {
		String name = "files-" + System.nanoTime();
		try (S3Client s3 = s3()) {
			s3.createBucket((request) -> request.bucket(name));
		}
		return name;
	}

	@Test
	public void describedWithItsBucket() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		S3FileStoreDeployment.describe(template, BUCKET, java.util.List.of());
		Seed seed = template.getSeeds().get("files-" + BUCKET);
		assertEquals(FilesSeedType.TYPE, seed.getType());
		assertEquals(Map.of(FilesSeedType.BUCKET_SETTING, BUCKET), seed.getSettings());
	}

	@UsesAwsEmulatorTest
	public void savesThenRestoresIntoAFreshBucket(@TempDir Path saved, @TempDir Path again) throws Exception {
		String first = bucket();
		byte[] logo = { (byte) 0x89, 'P', 'N', 'G', 0, 1, 2 };
		try (S3Client s3 = s3()) {
			s3.putObject((request) -> request.bucket(first).key("logos/shop.png").contentType("image/png"),
					RequestBody.fromBytes(logo));
			s3.putObject((request) -> request.bucket(first).key("menu.txt").contentType("text/plain"),
					RequestBody.fromString("Scones"));
		}
		Map<String, Object> settings = Map.of(FilesSeedType.BUCKET_SETTING, BUCKET);
		FilesSeedType type = new FilesSeedType();
		type.save(settings, saved, context(first));
		assertEquals("logos/shop.png\timage/png\nmenu.txt\ttext/plain\n",
				Files.readString(FilesSeedType.typesFile(saved, BUCKET)));

		// Restored into a bucket with nothing in it
		String fresh = bucket();
		type.restore(settings, saved, context(fresh));
		try (S3Client s3 = s3()) {
			var got = s3.getObjectAsBytes((request) -> request.bucket(fresh).key("logos/shop.png"));
			assertArrayEquals(logo, got.asByteArray());
			assertEquals("image/png", got.response().contentType());
			assertEquals("Scones", s3.getObjectAsBytes((request) -> request.bucket(fresh).key("menu.txt"))
					.asString(StandardCharsets.UTF_8));
		}
		type.save(settings, again, context(fresh));
		assertEquals(Files.readString(FilesSeedType.typesFile(saved, BUCKET)),
				Files.readString(FilesSeedType.typesFile(again, BUCKET)), "Saved again the same");
		assertArrayEquals(logo, Files.readAllBytes(FilesSeedType.filesFolder(again, BUCKET).resolve("logos/shop.png")));
	}

	@UsesAwsEmulatorTest
	public void savesNothingOfAnEmptyBucket(@TempDir Path saved) throws Exception {
		new FilesSeedType().save(Map.of(FilesSeedType.BUCKET_SETTING, BUCKET), saved, context(bucket()));
		assertFalse(Files.exists(FilesSeedType.typesFile(saved, BUCKET)));
	}

}
