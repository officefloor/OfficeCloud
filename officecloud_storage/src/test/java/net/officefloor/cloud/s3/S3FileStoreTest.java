package net.officefloor.cloud.s3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.ContentSecurityPolicy;
import net.officefloor.cloud.storage.FileStore;
import net.officefloor.cloud.storage.StoredFile;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.Parameter;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Tests the {@link FileStore} in S3, against AWS Emulator, where the bucket
 * comes from compiling the application.
 *
 * @author Daniel Sagenschneider
 */
public class S3FileStoreTest {

	private static final String ORIGIN = "https://app.example.com";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	private static OfficeFloor officeFloor;

	private static FileStore store;

	public static class CaptureSection {
		public void service(@Parameter String ignore, FileStore fileStore) {
			store = fileStore;
		}
	}

	private static CompileOfficeFloor compiler() {
		CompileOfficeFloor compiler = new CompileOfficeFloor();
		compiler.office((context) -> {
			OfficeManagedObjectSource mos = context.getOfficeArchitect()
					.addOfficeManagedObjectSource("FILES", FileStoreManagedObjectSource.class.getName());
			mos.addProperty(FileStoreManagedObjectSource.PROPERTY_ORIGINS, ORIGIN);
			mos.addOfficeManagedObject("FILES", ManagedObjectScope.THREAD);
			context.addSection("SECTION", CaptureSection.class);
		});
		return compiler;
	}

	@BeforeAll
	public static void open() throws Throwable {
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}
		officeFloor = compiler().compileAndOpenOfficeFloor();
		CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.service", "capture");
	}

	@AfterAll
	public static void close() throws Exception {
		if (officeFloor != null) {
			officeFloor.close();
		}
	}

	/*
	 * ===================== Described while compiling ======================
	 */

	@Test
	public void describesBucketWhileCompiling() throws Exception {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null);
		AwsDeployment.setCurrent(collect);
		try {
			compiler().compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}
		CloudFormationTemplate template = collect.getTemplate();
		Map<String, Object> bucket = template.getResources().get("BucketFiles").getProperties();
		assertEquals(Map.of("BlockPublicAcls", true, "BlockPublicPolicy", true, "IgnorePublicAcls", true,
				"RestrictPublicBuckets", true), bucket.get("PublicAccessBlockConfiguration"), "Private");
		assertEquals(Set.of("s3-cors:files"), template.getAfterDeployments().keySet(), "Browser from the app only");
		assertTrue(template.toJson().contains("\"aws:SecureTransport\":\"false\""), "TLS only");
		assertEquals(Set.of(S3FileStoreDeployment.bucketSetting("files")), template.getSettings().keySet());
		assertEquals(2, template.getStatements().size());
		assertEquals(List.of("s3:GetObject", "s3:PutObject", "s3:DeleteObject"),
				template.getStatements().get(0).getActions());
		assertEquals(CloudFormationTemplate.sub("${BucketFiles.Arn}/*"), template.getStatements().get(0).getResource(),
				"This bucket only");
		// Pages reach this bucket only, at both its addresses
		@SuppressWarnings("unchecked")
		Map<String, List<Object>> sources = (Map<String, List<Object>>) ContentSecurityPolicy.of(template).save()
				.get("Sources");
		List<Object> bucketAddresses = List.of(CloudFormationTemplate.sub("https://${BucketFiles.DomainName}"),
				CloudFormationTemplate.sub("https://${BucketFiles.RegionalDomainName}"));
		assertEquals(Set.copyOf(S3FileStoreDeployment.CONTENT_SECURITY_POLICY_DIRECTIVES), sources.keySet());
		for (String directive : S3FileStoreDeployment.CONTENT_SECURITY_POLICY_DIRECTIVES) {
			assertEquals(bucketAddresses, sources.get(directive), directive);
		}
		@SuppressWarnings("unchecked")
		List<Object> parts = (List<Object>) ((List<Object>) ((Map<String, Object>) ContentSecurityPolicy.of(template)
				.getPolicy()).get("Fn::Join")).get(1);
		int imageSources = parts.indexOf("; img-src");
		assertEquals("'self'", parts.get(imageSources + 2), "Keeps the application's own");
		assertEquals(bucketAddresses.get(0), parts.get(imageSources + 4), "Then the bucket");
	}

	/*
	 * ===================== Deployed to the emulator ======================
	 */

	@UsesAwsEmulatorTest
	public void bucketSettingsDeployed() {
		String bucket = emulator.getDeployment().getSetting(S3FileStoreDeployment.bucketSetting("files"));
		try (S3Client s3 = emulator.client(S3Client.builder().forcePathStyle(true))) {
			assertTrue(s3.getPublicAccessBlock((request) -> request.bucket(bucket)).publicAccessBlockConfiguration()
					.restrictPublicBuckets());
			assertEquals("AES256", s3.getBucketEncryption((request) -> request.bucket(bucket))
					.serverSideEncryptionConfiguration().rules().get(0).applyServerSideEncryptionByDefault()
					.sseAlgorithmAsString());
			assertEquals(7, s3.getBucketLifecycleConfiguration((request) -> request.bucket(bucket)).rules().get(0)
					.abortIncompleteMultipartUpload().daysAfterInitiation());
			assertEquals(List.of(ORIGIN),
					s3.getBucketCors((request) -> request.bucket(bucket)).corsRules().get(0).allowedOrigins());
		}
	}

	@UsesAwsEmulatorTest
	public void putGetListDelete() throws Exception {
		store.put("receipts/user-1/a.txt", "first".getBytes(StandardCharsets.UTF_8), "text/plain");
		store.put("receipts/user-1/b.txt", "second".getBytes(StandardCharsets.UTF_8), "text/plain");
		store.put("receipts/user-2/c.txt", "other".getBytes(StandardCharsets.UTF_8), "text/plain");

		assertEquals(List.of("receipts/user-1/a.txt", "receipts/user-1/b.txt"), store.list("receipts/user-1/"));
		try (StoredFile file = store.get("receipts/user-1/a.txt").orElseThrow()) {
			assertEquals("text/plain", file.getContentType());
			assertEquals(5, file.getSize());
			assertEquals("first", new String(file.getContent().readAllBytes(), StandardCharsets.UTF_8));
		}
		assertEquals(Optional.empty(), store.get("receipts/none.txt"));

		store.delete("receipts/user-1/a.txt");
		store.delete("receipts/user-1/a.txt"); // nothing happens
		assertEquals(List.of("receipts/user-1/b.txt"), store.list("receipts/user-1/"));
	}

	@UsesAwsEmulatorTest
	public void browserUploadsAndDownloadsDirectly() throws Exception {
		byte[] large = new byte[7 * 1024 * 1024]; // more than a Lambda request carries
		for (int i = 0; i < large.length; i++) {
			large[i] = (byte) (i % 251);
		}

		// Upload straight to the store
		URI upload = store.uploadUrl("videos/clip.bin", "application/octet-stream", large.length,
				Duration.ofMinutes(5));
		assertFalse(upload.toString().contains("Secret"), "Signed, not holding credentials");
		HttpResponse<String> put = browser().send(HttpRequest.newBuilder(upload)
				.header("Content-Type", "application/octet-stream").PUT(HttpRequest.BodyPublishers.ofByteArray(large))
				.build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(200, put.statusCode(), put.body());
		try (StoredFile file = store.get("videos/clip.bin").orElseThrow()) {
			assertEquals(large.length, file.getSize());
		}

		// Download straight from the store, saved under a name
		URI download = store.downloadUrl("videos/clip.bin", Duration.ofMinutes(5), "My \"clip\".bin");
		HttpResponse<byte[]> get = browser().send(HttpRequest.newBuilder(download).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
		assertEquals(200, get.statusCode());
		assertEquals(large.length, get.body().length);
		assertEquals("attachment; filename=\"My _clip_.bin\"",
				get.headers().firstValue("Content-Disposition").orElse(null));
	}

	@UsesAwsEmulatorTest
	public void uploadAddressOnlyForGivenSize() throws Exception {
		URI upload = store.uploadUrl("limits/small.txt", "text/plain", 5, Duration.ofMinutes(5));
		HttpResponse<String> bigger = browser().send(HttpRequest.newBuilder(upload).header("Content-Type", "text/plain")
				.PUT(HttpRequest.BodyPublishers.ofString("much bigger than five")).build(),
				HttpResponse.BodyHandlers.ofString());
		assertNotEquals(200, bigger.statusCode(), "A different size is refused");
		assertEquals(Optional.empty(), store.get("limits/small.txt"));
	}

	@UsesAwsEmulatorTest
	public void addressesLastAtMostAnHour() {
		assertThrows(IllegalArgumentException.class,
				() -> store.uploadUrl("a.txt", "text/plain", 1, Duration.ofHours(2)));
		assertThrows(IllegalArgumentException.class, () -> store.downloadUrl("a.txt", Duration.ZERO, null));
	}

	@Test
	public void keysChecked() {
		for (String bad : new String[] { null, "", "/root.txt", "a//b", "a/../b", "./a", "a\\b", "a\nb",
				"x".repeat(1025) }) {
			assertThrows(IllegalArgumentException.class, () -> FileStore.checkKey(bad), String.valueOf(bad));
		}
		assertEquals("receipts/user-1/2026-11.pdf", FileStore.checkKey("receipts/user-1/2026-11.pdf"));
	}

	/**
	 * A client trusting the emulator, as a browser reaches S3.
	 */
	private static HttpClient browser() throws Exception {
		SSLContext ssl = SSLContext.getInstance("TLS");
		ssl.init(null, emulator.getTrustManagers(), null);
		return HttpClient.newBuilder().sslContext(ssl).build();
	}


}
