package net.officefloor.cloud.authentication;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import net.officefloor.cloud.secrets.SecretNotFoundException;
import net.officefloor.cloud.secrets.Secrets;

/**
 * <p>
 * Encrypts the tokens of a session before they are stored, with AES GCM.
 * <p>
 * The key is a secret: 32 random bytes, Base64 encoded. A previous key may also
 * be given, so sessions stored before the key changed can still be read. Each
 * value is bound to its session, so it cannot be moved to another session.
 *
 * @author Daniel Sagenschneider
 */
public final class SessionCipher {

	/**
	 * Default name of the secret holding the key.
	 */
	public static final String DEFAULT_KEY_SECRET = "cognito.session.key";

	/**
	 * Suffix of the secret holding the previous key, after the key is changed.
	 */
	public static final String PREVIOUS_KEY_SUFFIX = ".previous";

	/**
	 * Marks the format of an encrypted value.
	 */
	private static final String FORMAT = "v1.";

	private static final int KEY_LENGTH = 32;

	private static final int KEY_ID_LENGTH = 4;

	private static final int IV_LENGTH = 12;

	private static final int TAG_BITS = 128;

	private static final SecureRandom random = new SecureRandom();

	/**
	 * Creates a new key, Base64 encoded, to store as the secret.
	 *
	 * @return New key, Base64 encoded.
	 */
	public static String generateKey() {
		byte[] key = new byte[KEY_LENGTH];
		random.nextBytes(key);
		return Base64.getEncoder().encodeToString(key);
	}

	/**
	 * Creates the {@link SessionCipher} from the keys held in {@link Secrets}.
	 *
	 * @param secrets   {@link Secrets}.
	 * @param keySecret Name of the secret holding the key.
	 * @return {@link SessionCipher}.
	 * @throws SecretNotFoundException If no key.
	 */
	public static SessionCipher fromSecrets(Secrets secrets, String keySecret) throws SecretNotFoundException {
		Key current = new Key(keySecret, secrets.getSecret(keySecret).reveal());
		Key previous;
		try {
			String previousName = keySecret + PREVIOUS_KEY_SUFFIX;
			previous = new Key(previousName, secrets.getSecret(previousName).reveal());
		} catch (SecretNotFoundException ex) {
			previous = null;
		}
		return new SessionCipher(current, previous);
	}

	/**
	 * A key.
	 */
	static final class Key {

		private final SecretKeySpec key;

		private final byte[] id;

		/**
		 * Instantiate.
		 *
		 * @param name   Name of the secret, for errors. Never the value.
		 * @param base64 Key, Base64 encoded.
		 */
		Key(String name, String base64) {
			byte[] bytes;
			try {
				bytes = Base64.getDecoder().decode(base64.trim());
			} catch (IllegalArgumentException ex) {
				bytes = new byte[0];
			}
			if (bytes.length != KEY_LENGTH) {
				throw new IllegalStateException(
						"Secret '" + name + "' must be " + KEY_LENGTH + " random bytes, Base64 encoded");
			}
			this.key = new SecretKeySpec(bytes, "AES");
			try {
				this.id = Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(bytes), KEY_ID_LENGTH);
			} catch (Exception ex) {
				throw new IllegalStateException("Unable to identify session key", ex);
			}
		}
	}

	/**
	 * Key to encrypt with.
	 */
	private final Key current;

	/**
	 * Previous key, only to decrypt. May be <code>null</code>.
	 */
	private final Key previous;

	/**
	 * Instantiate.
	 *
	 * @param current  Key to encrypt with.
	 * @param previous Previous key, only to decrypt. May be <code>null</code>.
	 */
	SessionCipher(Key current, Key previous) {
		this.current = current;
		this.previous = previous;
	}

	/**
	 * Encrypts the value.
	 *
	 * @param value   Value.
	 * @param binding Binds the value to its session, such as the store key.
	 * @return Encrypted value.
	 */
	public String encrypt(String value, String binding) {
		try {
			byte[] iv = new byte[IV_LENGTH];
			random.nextBytes(iv);
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, this.current.key, new GCMParameterSpec(TAG_BITS, iv));
			cipher.updateAAD(binding.getBytes(StandardCharsets.UTF_8));
			byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
			ByteBuffer buffer = ByteBuffer.allocate(KEY_ID_LENGTH + IV_LENGTH + encrypted.length);
			buffer.put(this.current.id).put(iv).put(encrypted);
			return FORMAT + Base64.getUrlEncoder().withoutPadding().encodeToString(buffer.array());
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to encrypt session", ex);
		}
	}

	/**
	 * Decrypts the value.
	 *
	 * @param encrypted Encrypted value.
	 * @param binding   Binding used to encrypt.
	 * @return Value.
	 * @throws IllegalArgumentException If unable to decrypt, such as the key no
	 *                                  longer being available, or the value being
	 *                                  changed or moved.
	 */
	public String decrypt(String encrypted, String binding) throws IllegalArgumentException {
		if ((encrypted == null) || (!encrypted.startsWith(FORMAT))) {
			throw new IllegalArgumentException("Not an encrypted session value");
		}
		byte[] bytes;
		try {
			bytes = Base64.getUrlDecoder().decode(encrypted.substring(FORMAT.length()));
		} catch (IllegalArgumentException ex) {
			throw new IllegalArgumentException("Not an encrypted session value");
		}
		if (bytes.length < KEY_ID_LENGTH + IV_LENGTH + (TAG_BITS / 8)) {
			throw new IllegalArgumentException("Not an encrypted session value");
		}

		// Find the key
		byte[] id = Arrays.copyOfRange(bytes, 0, KEY_ID_LENGTH);
		Key key;
		if (Arrays.equals(id, this.current.id)) {
			key = this.current;
		} else if ((this.previous != null) && (Arrays.equals(id, this.previous.id))) {
			key = this.previous;
		} else {
			throw new IllegalArgumentException("Session key no longer available");
		}

		// Decrypt
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key.key,
					new GCMParameterSpec(TAG_BITS, bytes, KEY_ID_LENGTH, IV_LENGTH));
			cipher.updateAAD(binding.getBytes(StandardCharsets.UTF_8));
			byte[] value = cipher.doFinal(bytes, KEY_ID_LENGTH + IV_LENGTH, bytes.length - KEY_ID_LENGTH - IV_LENGTH);
			return new String(value, StandardCharsets.UTF_8);
		} catch (Exception ex) {
			throw new IllegalArgumentException("Session value was changed or moved");
		}
	}

	@Override
	public String toString() {
		return "SessionCipher[keys=****]";
	}

}
