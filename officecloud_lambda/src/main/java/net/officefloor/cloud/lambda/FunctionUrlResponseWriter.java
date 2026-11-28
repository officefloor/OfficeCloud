package net.officefloor.cloud.lambda;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import net.officefloor.server.http.HttpHeaderValue;
import net.officefloor.server.http.HttpResponseWriter;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.HttpVersion;
import net.officefloor.server.http.WritableHttpCookie;
import net.officefloor.server.http.WritableHttpHeader;
import net.officefloor.server.stream.BufferJvmFix;
import net.officefloor.server.stream.StreamBuffer;
import net.officefloor.server.stream.StreamBufferPool;

/**
 * {@link HttpResponseWriter} capturing the response for the function URL.
 *
 * @author Daniel Sagenschneider
 */
class FunctionUrlResponseWriter implements HttpResponseWriter<ByteBuffer> {

	/**
	 * Captured response.
	 */
	static class Response {

		final int statusCode;

		final Map<String, String> headers;

		final List<String> cookies;

		final byte[] body;

		Response(int statusCode, Map<String, String> headers, List<String> cookies, byte[] body) {
			this.statusCode = statusCode;
			this.headers = headers;
			this.cookies = cookies;
			this.body = body;
		}
	}

	/**
	 * {@link StreamBufferPool}.
	 */
	private final StreamBufferPool<ByteBuffer> bufferPool;

	/**
	 * Signals the response is written.
	 */
	private final CountDownLatch written = new CountDownLatch(1);

	/**
	 * {@link Response}.
	 */
	private volatile Response response;

	/**
	 * Failure in writing the response.
	 */
	private volatile IOException failure;

	/**
	 * Instantiate.
	 *
	 * @param bufferPool {@link StreamBufferPool}.
	 */
	FunctionUrlResponseWriter(StreamBufferPool<ByteBuffer> bufferPool) {
		this.bufferPool = bufferPool;
	}

	/**
	 * Waits for the response.
	 *
	 * @param timeout Longest time to wait.
	 * @param unit    {@link TimeUnit} of the timeout.
	 * @return {@link Response}, or <code>null</code> if not written in time.
	 * @throws IOException          If failed to write the response.
	 * @throws InterruptedException If interrupted waiting.
	 */
	Response await(long timeout, TimeUnit unit) throws IOException, InterruptedException {
		if (!this.written.await(timeout, unit)) {
			return null;
		}
		IOException ex = this.failure;
		if (ex != null) {
			throw ex;
		}
		return this.response;
	}

	/*
	 * ===================== HttpResponseWriter ========================
	 */

	@Override
	public void writeHttpResponse(HttpVersion version, HttpStatus status, WritableHttpHeader headHttpHeader,
			WritableHttpCookie headHttpCookie, long contentLength, HttpHeaderValue contentType,
			StreamBuffer<ByteBuffer> contentHeadStreamBuffer) {
		try {

			// Headers, joining repeated ones as the function URL takes one value each
			Map<String, String> headers = new LinkedHashMap<>();
			for (WritableHttpHeader header = headHttpHeader; header != null; header = header.next) {
				headers.merge(header.getName(), header.getValue(), (existing, value) -> existing + ", " + value);
			}
			if (contentType != null) {
				headers.put("Content-Type", contentType.getValue());
			}

			// Each cookie separately, as they cannot be joined
			List<String> cookies = new ArrayList<>();
			for (WritableHttpCookie cookie = headHttpCookie; cookie != null; cookie = cookie.next) {
				cookies.add(cookie.toResponseHeaderValue());
			}

			// Entity
			ByteArrayOutputStream body = new ByteArrayOutputStream(contentLength > 0 ? (int) contentLength : 32);
			for (StreamBuffer<ByteBuffer> stream = contentHeadStreamBuffer; stream != null; stream = stream.next) {
				if (stream.pooledBuffer != null) {
					ByteBuffer buffer = stream.pooledBuffer;
					BufferJvmFix.flip(buffer);
					write(buffer, body);

				} else if (stream.unpooledByteBuffer != null) {
					write(stream.unpooledByteBuffer.duplicate(), body);

				} else {
					this.writeFile(stream, body);
				}
			}

			this.response = new Response(status.getStatusCode(), headers, cookies, body.toByteArray());

		} catch (IOException ex) {
			this.failure = ex;
		} finally {

			// Release the buffers, as now written
			StreamBuffer<ByteBuffer> stream = contentHeadStreamBuffer;
			while (stream != null) {
				StreamBuffer<ByteBuffer> release = stream;
				stream = stream.next;
				release.release();
			}

			this.written.countDown();
		}
	}

	/**
	 * Writes the remaining bytes of the buffer.
	 *
	 * @param buffer {@link ByteBuffer}.
	 * @param body   Body to write to.
	 */
	private static void write(ByteBuffer buffer, ByteArrayOutputStream body) {
		byte[] bytes = new byte[BufferJvmFix.limit(buffer) - BufferJvmFix.position(buffer)];
		buffer.get(bytes);
		body.write(bytes, 0, bytes.length);
	}

	/**
	 * Writes the file content.
	 *
	 * @param stream {@link StreamBuffer} for the file.
	 * @param body   Body to write to.
	 * @throws IOException If fails to read the file.
	 */
	private void writeFile(StreamBuffer<ByteBuffer> stream, ByteArrayOutputStream body) throws IOException {
		StreamBuffer<ByteBuffer> streamBuffer = this.bufferPool.getPooledStreamBuffer();
		boolean isWritten = false;
		try {
			ByteBuffer buffer = streamBuffer.pooledBuffer;
			long position = stream.fileBuffer.position;
			long remaining = stream.fileBuffer.count; // negative for rest of file
			while (remaining != 0) {
				BufferJvmFix.clear(buffer);
				if ((remaining > 0) && (remaining < buffer.capacity())) {
					BufferJvmFix.limit(buffer, (int) remaining);
				}
				int bytesRead = stream.fileBuffer.file.read(buffer, position);
				if (bytesRead <= 0) {
					break; // end of file
				}
				position += bytesRead;
				if (remaining > 0) {
					remaining -= bytesRead;
				}
				BufferJvmFix.flip(buffer);
				write(buffer, body);
			}
			isWritten = true;
		} finally {
			streamBuffer.release();
			if (stream.fileBuffer.callback != null) {
				stream.fileBuffer.callback.complete(stream.fileBuffer.file, isWritten);
			}
		}
	}

}
