package net.officefloor.cloud.s3;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import net.officefloor.cloud.storage.FileStore;
import net.officefloor.cloud.storage.StoredFile;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * {@link FileStore} in an S3 bucket.
 *
 * @author Daniel Sagenschneider
 */
public class S3FileStore implements FileStore {

	private final S3Client client;

	private final S3Presigner presigner;

	private final String bucket;

	/**
	 * Instantiate.
	 *
	 * @param client    {@link S3Client}.
	 * @param presigner {@link S3Presigner}.
	 * @param bucket    Name of the bucket.
	 */
	public S3FileStore(S3Client client, S3Presigner presigner, String bucket) {
		this.client = client;
		this.presigner = presigner;
		this.bucket = bucket;
	}

	private static Duration checkDuration(Duration validFor) {
		if ((validFor == null) || validFor.isNegative() || validFor.isZero()
				|| (validFor.compareTo(MAX_URL_DURATION) > 0)) {
			throw new IllegalArgumentException("Address must last more than nothing and at most " + MAX_URL_DURATION);
		}
		return validFor;
	}

	/**
	 * Makes a download file name safe to quote in a header.
	 *
	 * @param name File name.
	 * @return Safe file name.
	 */
	private static String safeFileName(String name) {
		StringBuilder safe = new StringBuilder();
		for (char character : name.toCharArray()) {
			safe.append(((character < 0x20) || (character == '"') || (character == '\\') || (character > 0x7e)) ? '_'
					: character);
		}
		return safe.toString();
	}

	/*
	 * ======================== FileStore ==========================
	 */

	@Override
	public void put(String key, byte[] content, String contentType) {
		FileStore.checkKey(key);
		this.client.putObject((request) -> request.bucket(this.bucket).key(key).contentType(contentType),
				RequestBody.fromBytes(content));
	}

	@Override
	public Optional<StoredFile> get(String key) {
		FileStore.checkKey(key);
		try {
			ResponseInputStream<GetObjectResponse> object = this.client
					.getObject((request) -> request.bucket(this.bucket).key(key));
			GetObjectResponse response = object.response();
			return Optional.of(new StoredFile(response.contentType(), response.contentLength(), object));
		} catch (NoSuchKeyException ex) {
			return Optional.empty();
		}
	}

	@Override
	public void delete(String key) {
		FileStore.checkKey(key);
		this.client.deleteObject((request) -> request.bucket(this.bucket).key(key));
	}

	@Override
	public List<String> list(String prefix) {
		return this.client.listObjectsV2Paginator((request) -> request.bucket(this.bucket).prefix(prefix)).contents()
				.stream().map(S3Object::key).toList();
	}

	@Override
	public URI uploadUrl(String key, String contentType, long contentLength, Duration validFor) {
		FileStore.checkKey(key);
		if (contentLength < 0) {
			throw new IllegalArgumentException("Size must not be negative");
		}
		if ((contentType == null) || contentType.isBlank()) {
			throw new IllegalArgumentException("Give the content type");
		}
		Duration duration = checkDuration(validFor);
		try {
			return this.presigner
					.presignPutObject((presign) -> presign.signatureDuration(duration).putObjectRequest((request) -> request
							.bucket(this.bucket).key(key).contentType(contentType).contentLength(contentLength)))
					.url().toURI();
		} catch (java.net.URISyntaxException ex) {
			throw new IllegalStateException("Unable to create upload address", ex);
		}
	}

	@Override
	public URI downloadUrl(String key, Duration validFor, String downloadName) {
		FileStore.checkKey(key);
		Duration duration = checkDuration(validFor);
		String disposition = (downloadName == null) ? null
				: "attachment; filename=\"" + safeFileName(downloadName) + "\"";
		try {
			return this.presigner.presignGetObject((presign) -> presign.signatureDuration(duration)
					.getObjectRequest((request) -> request.bucket(this.bucket).key(key)
							.responseContentDisposition(disposition)))
					.url().toURI();
		} catch (java.net.URISyntaxException ex) {
			throw new IllegalStateException("Unable to create download address", ex);
		}
	}

	@Override
	public String toString() {
		return "S3FileStore[" + this.bucket + "]";
	}

}
