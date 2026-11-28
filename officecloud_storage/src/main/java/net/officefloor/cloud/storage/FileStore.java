package net.officefloor.cloud.storage;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * <p>
 * Stores files by key, such as <code>receipts/user-1/2026-11.pdf</code>.
 * Inject into OfficeFloor functions.
 * <p>
 * Small files may pass through the application with {@link #put} and
 * {@link #get}. Large files go directly between the browser and the store,
 * through addresses from {@link #uploadUrl} and {@link #downloadUrl}, as a
 * request through AWS Lambda carries at most 6 MB.
 * <p>
 * Keys are checked by {@link #checkKey(String)}.
 *
 * @author Daniel Sagenschneider
 */
public interface FileStore {

	/**
	 * Longest an upload or download address may last.
	 */
	Duration MAX_URL_DURATION = Duration.ofHours(1);

	/**
	 * Checks a key: 1 to 1024 characters, not starting with <code>/</code>, with
	 * no empty, <code>.</code> or <code>..</code> parts, and no control
	 * characters or backslashes.
	 *
	 * @param key Key.
	 * @return The key.
	 * @throws IllegalArgumentException If not a valid key.
	 */
	static String checkKey(String key) throws IllegalArgumentException {
		if ((key == null) || key.isEmpty() || (key.length() > 1024) || key.startsWith("/")) {
			throw new IllegalArgumentException("Not a valid file key");
		}
		for (String part : key.split("/", -1)) {
			if (part.isEmpty() || part.equals(".") || part.equals("..")) {
				throw new IllegalArgumentException("Not a valid file key");
			}
		}
		for (char character : key.toCharArray()) {
			if ((character < 0x20) || (character == 0x7f) || (character == '\\')) {
				throw new IllegalArgumentException("Not a valid file key");
			}
		}
		return key;
	}

	/**
	 * Stores a small file, replacing any with the key.
	 *
	 * @param key         Key.
	 * @param content     Content.
	 * @param contentType Content type, such as <code>application/pdf</code>.
	 */
	void put(String key, byte[] content, String contentType);

	/**
	 * Reads a file.
	 *
	 * @param key Key.
	 * @return {@link StoredFile} to read and close, or empty if none.
	 */
	Optional<StoredFile> get(String key);

	/**
	 * Deletes a file. Nothing happens if there is none.
	 *
	 * @param key Key.
	 */
	void delete(String key);

	/**
	 * Lists the keys starting with a prefix.
	 *
	 * @param prefix Prefix, such as <code>receipts/user-1/</code>.
	 * @return Keys, in order.
	 */
	List<String> list(String prefix);

	/**
	 * Creates an address the browser uploads a file to directly, with an HTTP
	 * <code>PUT</code> of exactly the given size and content type.
	 *
	 * @param key           Key.
	 * @param contentType   Content type the upload must have.
	 * @param contentLength Size in bytes the upload must have.
	 * @param validFor      How long the address works, at most
	 *                      {@link #MAX_URL_DURATION}.
	 * @return Address.
	 */
	URI uploadUrl(String key, String contentType, long contentLength, Duration validFor);

	/**
	 * Creates an address the browser downloads a file from directly.
	 *
	 * @param key          Key.
	 * @param validFor     How long the address works, at most
	 *                     {@link #MAX_URL_DURATION}.
	 * @param downloadName File name to save as, or <code>null</code> to show the
	 *                     file in the browser.
	 * @return Address.
	 */
	URI downloadUrl(String key, Duration validFor, String downloadName);

}
