package net.officefloor.cloud.authentication;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import net.officefloor.cloud.secrets.SecretNotFoundException;
import net.officefloor.cloud.secrets.Secrets;

/**
 * <p>
 * Encrypts the tokens of a session before they are stored, with AES GCM.
 * <p>
 * Each session's encryption key is derived, with HMAC SHA 256, from two parts:
 * <ul>
 * <li>the key held as a secret: 32 random bytes, Base64 encoded, and</li>
 * <li>the session secret: a random value held only in the browser's cookie,
 * never stored on the server.</li>
 * </ul>
 * So the stored tokens cannot be read with the secret key alone, nor with the
 * cookie alone. A previous key may also be given, so sessions stored before the
 * key changed can still be read. Each value is also bound to its session's
 * store key.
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
	private static final String FORMAT = "v2.";

	/**
	 * Separates the derived keys from other uses of the key.
	 */
	private static final byte[] DERIVE_LABEL = "officecloud.session.v2\u0000".getBytes(StandardCharsets.UTF_8);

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

		private final SecretKeySpec hmacKey;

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
			this.hmacKey = new SecretKeySpec(bytes, "HmacSHA256");
			try {
				this.id = Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(bytes), KEY_ID_LENGTH);
			} catch (Exception ex) {
				throw new IllegalStateException("Unable to identify session key", ex);
			}
		}

		/**
		 * Derives the encryption key for a session.
		 *
		 * @param sessionSecret Session secret.
		 * @return Encryption key for the session.
		 */
		private SecretKeySpec derive(byte[] sessionSecret) {
			try {
				Mac mac = Mac.getInstance("HmacSHA256");
				mac.init(this.hmacKey);
				mac.update(DERIVE_LABEL);
				return new SecretKeySpec(mac.doFinal(sessionSecret), "AES");
			} catch (Exception ex) {
				throw new IllegalStateException("Unable to derive session key", ex);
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
	 * Obtains the cipher for one session.
	 *
	 * @param sessionSecret Session secret, from the cookie only.
	 * @param binding       Binds the values to the session, such as its store key.
	 * @return {@link SessionEncryption} for the session.
	 * @throws IllegalArgumentException If the session secret is not valid.
	 */
	public SessionEncryption forSession(String sessionSecret, String binding) throws IllegalArgumentException {
		byte[] secret;
		try {
			secret = Base64.getUrlDecoder().decode(sessionSecret);
		} catch (IllegalArgumentException ex) {
			throw new IllegalArgumentException("Not a session secret");
		}
		if (secret.length < 16) {
			throw new IllegalArgumentException("Not a session secret");
		}
		return new SessionEncryption(secret, binding.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Encrypts and decrypts the values of one session.
	 */
	public final class SessionEncryption {

		private final byte[] sessionSecret;

		private final byte[] binding;

		private SessionEncryption(byte[] sessionSecret, byte[] binding) {
			this.sessionSecret = sessionSecret;
			this.binding = binding;
		}

		/**
		 * Encrypts the value, with the current key.
		 *
		 * @param value Value.
		 * @return Encrypted value.
		 */
		public String encrypt(String value) {
			Key current = SessionCipher.this.current;
			try {
				byte[] iv = new byte[IV_LENGTH];
				random.nextBytes(iv);
				Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
				cipher.init(Cipher.ENCRYPT_MODE, current.derive(this.sessionSecret), new GCMParameterSpec(TAG_BITS, iv));
				cipher.updateAAD(this.binding);
				byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
				ByteBuffer buffer = ByteBuffer.allocate(KEY_ID_LENGTH + IV_LENGTH + encrypted.length);
				buffer.put(current.id).put(iv).put(encrypted);
				return FORMAT + Base64.getUrlEncoder().withoutPadding().encodeToString(buffer.array());
			} catch (Exception ex) {
				throw new IllegalStateException("Unable to encrypt session", ex);
			}
		}

		/**
		 * Decrypts the value.
		 *
		 * @param encrypted Encrypted value.
		 * @return Value.
		 * @throws IllegalArgumentException If unable to decrypt, such as the wrong
		 *                                  session secret, the key no longer being
		 *                                  available, or the value being changed or
		 *                                  moved.
		 */
		public String decrypt(String encrypted) throws IllegalArgumentException {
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
			if (Arrays.equals(id, SessionCipher.this.current.id)) {
				key = SessionCipher.this.current;
			} else if ((SessionCipher.this.previous != null) && (Arrays.equals(id, SessionCipher.this.previous.id))) {
				key = SessionCipher.this.previous;
			} else {
				throw new IllegalArgumentException("Session key no longer available");
			}

			// Decrypt
			try {
				Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
				cipher.init(Cipher.DECRYPT_MODE, key.derive(this.sessionSecret),
						new GCMParameterSpec(TAG_BITS, bytes, KEY_ID_LENGTH, IV_LENGTH));
				cipher.updateAAD(this.binding);
				byte[] value = cipher.doFinal(bytes, KEY_ID_LENGTH + IV_LENGTH,
						bytes.length - KEY_ID_LENGTH - IV_LENGTH);
				return new String(value, StandardCharsets.UTF_8);
			} catch (Exception ex) {
				throw new IllegalArgumentException("Unable to decrypt session value");
			}
		}

		@Override
		public String toString() {
			return "SessionEncryption[****]";
		}
	}

	@Override
	public String toString() {
		return "SessionCipher[keys=****]";
	}

}
