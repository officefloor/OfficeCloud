package net.officefloor.cloud.storage;

import java.io.IOException;
import java.io.InputStream;

/**
 * A stored file being read. Close it when done.
 *
 * @author Daniel Sagenschneider
 */
public class StoredFile implements AutoCloseable {

	private final String contentType;

	private final long size;

	private final InputStream content;

	/**
	 * Instantiate.
	 *
	 * @param contentType Content type.
	 * @param size        Size in bytes.
	 * @param content     Content.
	 */
	public StoredFile(String contentType, long size, InputStream content) {
		this.contentType = contentType;
		this.size = size;
		this.content = content;
	}

	public String getContentType() {
		return this.contentType;
	}

	public long getSize() {
		return this.size;
	}

	/**
	 * Obtains the content, to read once.
	 *
	 * @return Content.
	 */
	public InputStream getContent() {
		return this.content;
	}

	@Override
	public void close() throws IOException {
		this.content.close();
	}

	@Override
	public String toString() {
		return "StoredFile[" + this.contentType + ", " + this.size + " bytes]";
	}

}
