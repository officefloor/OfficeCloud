package net.officefloor.cloud.store;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * <p>
 * Generic store of values by key, with optional expiry.
 * <p>
 * Application code depends on this interface, not on the cloud service behind
 * it. Inject into OfficeFloor functions as a managed object. On AWS it is
 * provided by
 * <code>net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource</code>.
 * <p>
 * An entry that has expired is treated as absent, even if the cloud service has
 * not yet removed it.
 * <p>
 * Any call may throw {@link StoreBusyException} when the store's capacity is
 * used up for the moment. Trying again shortly is likely to work.
 *
 * @author Daniel Sagenschneider
 */
public interface KeyValueStore {

	/**
	 * Obtains the values for the key.
	 *
	 * @param key Key.
	 * @return Values, or empty if there is no entry or it has expired.
	 */
	Optional<Map<String, String>> get(String key);

	/**
	 * Stores the values, only if there is no entry for the key or it has expired.
	 *
	 * @param key       Key.
	 * @param values    Values.
	 * @param expiresAt When the entry expires. <code>null</code> for never.
	 * @return <code>true</code> if stored. <code>false</code> if a live entry
	 *         already exists for the key.
	 */
	boolean putIfAbsent(String key, Map<String, String> values, Instant expiresAt);

	/**
	 * Stores the values, replacing any entry for the key.
	 *
	 * @param key       Key.
	 * @param values    Values.
	 * @param expiresAt When the entry expires. <code>null</code> for never.
	 */
	void put(String key, Map<String, String> values, Instant expiresAt);

	/**
	 * Replaces the values, only if a live entry exists for the key. So an entry
	 * removed, or expired, in the meantime is not brought back.
	 *
	 * @param key       Key.
	 * @param values    Values.
	 * @param expiresAt When the entry expires. <code>null</code> for never.
	 * @return <code>true</code> if replaced. <code>false</code> if no live entry
	 *         exists for the key.
	 */
	boolean replace(String key, Map<String, String> values, Instant expiresAt);

	/**
	 * Removes the entry for the key. Does nothing if there is none.
	 *
	 * @param key Key.
	 */
	void delete(String key);

}
