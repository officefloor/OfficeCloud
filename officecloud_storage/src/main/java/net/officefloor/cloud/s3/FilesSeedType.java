package net.officefloor.cloud.s3;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.SeedType;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * <p>
 * Seed of a bucket's files: each file under <code>files/&lt;bucket&gt;/</code>
 * of the seed folder, by its key, with the content type of each in
 * <code>files/&lt;bucket&gt;.types</code>, a line of its key, a tab, then its
 * content type. A file with no content type listed is
 * <code>application/octet-stream</code>.
 * <p>
 * Seed data is only ever loaded into AWS Emulator, never deployed to AWS.
 *
 * @author Daniel Sagenschneider
 */
public class FilesSeedType implements SeedType {

	/**
	 * Type of the seed.
	 */
	public static final String TYPE = "files";

	/**
	 * Folder of the seed folder holding each bucket's files.
	 */
	public static final String FOLDER = "files";

	/**
	 * Setting naming the bucket.
	 */
	public static final String BUCKET_SETTING = "bucket";

	/**
	 * Content type of a file with none listed.
	 */
	public static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";

	/**
	 * Describes the seed of a bucket.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param bucket   Logical name of the bucket.
	 */
	public static void describe(CloudFormationTemplate template, String bucket) {
		template.seed("files-" + bucket, TYPE, Map.of(BUCKET_SETTING, bucket));
	}

	/**
	 * Obtains the folder of a bucket's files.
	 *
	 * @param seed   Seed folder.
	 * @param bucket Logical name of the bucket.
	 * @return Folder of its files.
	 */
	public static Path filesFolder(Path seed, String bucket) {
		return seed.resolve(FOLDER).resolve(bucket);
	}

	/**
	 * Obtains the file listing the content type of each file.
	 *
	 * @param seed   Seed folder.
	 * @param bucket Logical name of the bucket.
	 * @return File of the content types.
	 */
	public static Path typesFile(Path seed, String bucket) {
		return seed.resolve(FOLDER).resolve(bucket + ".types");
	}

	private static String bucket(Map<String, Object> settings) {
		String bucket = (String) settings.get(BUCKET_SETTING);
		if ((bucket == null) || bucket.isBlank()) {
			throw new IllegalArgumentException("Seed of files needs its " + BUCKET_SETTING);
		}
		return bucket;
	}

	private static S3Client s3(AfterDeploymentContext context) {
		return context.configure(S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder())
				.forcePathStyle(context.getEndpoint().isPresent())).build();
	}

	/*
	 * ======================== SeedType ===========================
	 */

	@Override
	public String getType() {
		return TYPE;
	}

	@Override
	public void load(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception {
		String bucket = bucket(settings);
		Path folder = filesFolder(seed, bucket);
		if (!Files.isDirectory(folder)) {
			return; // starts with no files
		}
		Map<String, String> types = new TreeMap<>();
		Path typesFile = typesFile(seed, bucket);
		if (Files.isRegularFile(typesFile)) {
			for (String line : Files.readAllLines(typesFile, StandardCharsets.UTF_8)) {
				if (line.isBlank()) {
					continue;
				}
				int tab = line.indexOf('\t');
				if (tab <= 0) {
					throw new IllegalArgumentException("Seed files " + typesFile.getFileName()
							+ " must have a line of each key, a tab, then its content type");
				}
				types.put(line.substring(0, tab), line.substring(tab + 1).strip());
			}
		}
		List<Path> files;
		try (Stream<Path> walked = Files.walk(folder)) {
			files = walked.filter(Files::isRegularFile).sorted().toList();
		}
		String bucketName = context.getSetting(S3FileStoreDeployment.bucketSetting(bucket));
		try (S3Client s3 = s3(context)) {
			for (Path file : files) {
				String key = folder.relativize(file).toString().replace('\\', '/');
				String contentType = types.getOrDefault(key, DEFAULT_CONTENT_TYPE);
				s3.putObject((request) -> request.bucket(bucketName).key(key).contentType(contentType),
						RequestBody.fromFile(file));
			}
		}
	}

	/**
	 * Saves each file of the bucket, with its content type. A bucket with no
	 * files writes nothing.
	 */
	@Override
	public void save(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception {
		String bucket = bucket(settings);
		String bucketName = context.getSetting(S3FileStoreDeployment.bucketSetting(bucket));
		Path folder = filesFolder(saved, bucket);
		List<String> types = new ArrayList<>();
		try (S3Client s3 = s3(context)) {
			for (S3Object object : s3.listObjectsV2Paginator((request) -> request.bucket(bucketName)).contents()) {
				Path file = folder.resolve(object.key());
				if (!file.normalize().startsWith(folder)) {
					throw new IllegalStateException("A file's key leaves the bucket's folder");
				}
				Files.createDirectories(file.getParent());
				var got = s3.getObjectAsBytes((request) -> request.bucket(bucketName).key(object.key()));
				Files.write(file, got.asByteArray());
				String contentType = got.response().contentType();
				types.add(object.key() + "\t" + ((contentType == null) ? DEFAULT_CONTENT_TYPE : contentType));
			}
		}
		if (!types.isEmpty()) {
			java.util.Collections.sort(types);
			Files.writeString(typesFile(saved, bucket), String.join("\n", types) + "\n", StandardCharsets.UTF_8);
		}
	}

	/**
	 * Restores as seed files load, into the bucket deployed.
	 */
	@Override
	public void restore(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception {
		this.load(settings, saved, context);
	}

}
