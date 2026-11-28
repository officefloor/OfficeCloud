package net.officefloor.cloud.authentication;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.cloud.store.StoreBusyException;
import net.officefloor.server.http.HttpException;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.WritableHttpHeader;

/**
 * <p>
 * {@link KeyValueStore} that answers a request with <code>503</code> and
 * <code>Retry-After</code> when the store is busy, such as when DynamoDB
 * throttles because its capacity is used up for the moment.
 * <p>
 * Without this, the busy store would be an unhandled error, answered with
 * <code>500</code> and its stack trace. A <code>503</code> tells the browser and
 * front end to try again shortly.
 *
 * @author Daniel Sagenschneider
 */
public class BusyAnswerKeyValueStore implements KeyValueStore {

	/**
	 * Seconds to wait before trying again.
	 */
	public static final String RETRY_AFTER_SECONDS = "1";

	/**
	 * Creates the {@link HttpException} for a busy store.
	 *
	 * @return {@link HttpException}.
	 */
	public static HttpException busy() {
		return new HttpException(HttpStatus.SERVICE_UNAVAILABLE,
				new WritableHttpHeader[] { new WritableHttpHeader("Retry-After", RETRY_AFTER_SECONDS),
						new WritableHttpHeader("Cache-Control", "no-store") },
				null);
	}

	private final KeyValueStore delegate;

	/**
	 * Instantiate.
	 *
	 * @param delegate {@link KeyValueStore} to use.
	 */
	public BusyAnswerKeyValueStore(KeyValueStore delegate) {
		this.delegate = delegate;
	}

	private static <T> T answer(Supplier<T> call) {
		try {
			return call.get();
		} catch (StoreBusyException ex) {
			throw busy();
		}
	}

	@Override
	public Optional<Map<String, String>> get(String key) {
		return answer(() -> this.delegate.get(key));
	}

	@Override
	public boolean putIfAbsent(String key, Map<String, String> values, Instant expiresAt) {
		return answer(() -> this.delegate.putIfAbsent(key, values, expiresAt));
	}

	@Override
	public void put(String key, Map<String, String> values, Instant expiresAt) {
		answer(() -> {
			this.delegate.put(key, values, expiresAt);
			return null;
		});
	}

	@Override
	public boolean replace(String key, Map<String, String> values, Instant expiresAt) {
		return answer(() -> this.delegate.replace(key, values, expiresAt));
	}

	@Override
	public void delete(String key) {
		answer(() -> {
			this.delegate.delete(key);
			return null;
		});
	}

	@Override
	public String toString() {
		return this.delegate.toString();
	}

}
