package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.officefloor.cloud.secrets.Secret;
import net.officefloor.cloud.secrets.SecretNotFoundException;
import net.officefloor.cloud.secrets.Secrets;

/**
 * Tests the {@link SessionCipher}.
 *
 * @author Daniel Sagenschneider
 */
public class SessionCipherTest {

	private static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.signature";

	private static final String BINDING = "store-key";

	private static String sessionSecret() {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private static SessionCipher cipher(String key, String previousKey) {
		return new SessionCipher(new SessionCipher.Key("key", key),
				(previousKey == null) ? null : new SessionCipher.Key("previous", previousKey));
	}

	@Test
	public void roundTrip() {
		SessionCipher.SessionEncryption session = cipher(SessionCipher.generateKey(), null)
				.forSession(sessionSecret(), BINDING);
		String encrypted = session.encrypt(TOKEN);
		assertFalse(encrypted.contains("eyJ"), "Should not be readable: " + encrypted);
		assertEquals(TOKEN, session.decrypt(encrypted));
	}

	@Test
	public void differentEachTime() {
		SessionCipher.SessionEncryption session = cipher(SessionCipher.generateKey(), null)
				.forSession(sessionSecret(), BINDING);
		assertNotEquals(session.encrypt(TOKEN), session.encrypt(TOKEN));
	}

	@Test
	public void needsSessionSecret() {
		SessionCipher cipher = cipher(SessionCipher.generateKey(), null);
		String encrypted = cipher.forSession(sessionSecret(), BINDING).encrypt(TOKEN);

		// Secret key alone, without the session secret, cannot decrypt
		assertThrows(IllegalArgumentException.class,
				() -> cipher.forSession(sessionSecret(), BINDING).decrypt(encrypted));
	}

	@Test
	public void needsSecretKey() {
		String sessionSecret = sessionSecret();
		String encrypted = cipher(SessionCipher.generateKey(), null).forSession(sessionSecret, BINDING)
				.encrypt(TOKEN);

		// Session secret alone, without the secret key, cannot decrypt
		assertThrows(IllegalArgumentException.class, () -> cipher(SessionCipher.generateKey(), null)
				.forSession(sessionSecret, BINDING).decrypt(encrypted));
	}

	@Test
	public void boundToSession() {
		SessionCipher cipher = cipher(SessionCipher.generateKey(), null);
		String sessionSecret = sessionSecret();
		String encrypted = cipher.forSession(sessionSecret, BINDING).encrypt(TOKEN);
		assertThrows(IllegalArgumentException.class,
				() -> cipher.forSession(sessionSecret, "other-store-key").decrypt(encrypted));
	}

	@Test
	public void invalidSessionSecret() {
		SessionCipher cipher = cipher(SessionCipher.generateKey(), null);
		assertThrows(IllegalArgumentException.class, () -> cipher.forSession("short", BINDING));
		assertThrows(IllegalArgumentException.class, () -> cipher.forSession("not base64!", BINDING));
	}

	@Test
	public void changedValueRefused() {
		SessionCipher.SessionEncryption session = cipher(SessionCipher.generateKey(), null)
				.forSession(sessionSecret(), BINDING);
		String encrypted = session.encrypt(TOKEN);
		byte[] bytes = Base64.getUrlDecoder().decode(encrypted.substring("v2.".length()));
		bytes[bytes.length - 1] ^= 0x01; // flip one bit of the encrypted value
		String changed = "v2." + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		assertThrows(IllegalArgumentException.class, () -> session.decrypt(changed));
		assertThrows(IllegalArgumentException.class, () -> session.decrypt(TOKEN));
		assertThrows(IllegalArgumentException.class, () -> session.decrypt(null));
		assertThrows(IllegalArgumentException.class, () -> session.decrypt("v2.AAAA"));
		assertThrows(IllegalArgumentException.class, () -> session.decrypt("v1." + encrypted.substring(3)),
				"Earlier format is not read");
	}

	@Test
	public void previousKeyStillDecrypts() {
		String oldKey = SessionCipher.generateKey();
		String sessionSecret = sessionSecret();
		String encrypted = cipher(oldKey, null).forSession(sessionSecret, BINDING).encrypt(TOKEN);

		// After the key changes, with the old key as previous
		SessionCipher.SessionEncryption rotated = cipher(SessionCipher.generateKey(), oldKey)
				.forSession(sessionSecret, BINDING);
		assertEquals(TOKEN, rotated.decrypt(encrypted));

		// New values use the new key, which the old cipher cannot read
		String reEncrypted = rotated.encrypt(TOKEN);
		assertThrows(IllegalArgumentException.class,
				() -> cipher(oldKey, null).forSession(sessionSecret, BINDING).decrypt(reEncrypted));
	}

	@Test
	public void removedKeyRefused() {
		String sessionSecret = sessionSecret();
		String encrypted = cipher(SessionCipher.generateKey(), null).forSession(sessionSecret, BINDING)
				.encrypt(TOKEN);
		assertThrows(IllegalArgumentException.class, () -> cipher(SessionCipher.generateKey(), null)
				.forSession(sessionSecret, BINDING).decrypt(encrypted));
	}

	@Test
	public void badKeyNamesSecretOnly() {
		String shortKey = Base64.getEncoder().encodeToString("too-short-key".getBytes());
		IllegalStateException ex = assertThrows(IllegalStateException.class,
				() -> new SessionCipher.Key("cognito.session.key", shortKey));
		assertTrue(ex.getMessage().contains("cognito.session.key"), "Should name the secret: " + ex.getMessage());
		assertFalse(ex.getMessage().contains(shortKey), "Must not show the value");
		assertThrows(IllegalStateException.class, () -> new SessionCipher.Key("key", "not base64!"));
	}

	@Test
	public void fromSecrets() {
		String oldKey = SessionCipher.generateKey();
		String sessionSecret = sessionSecret();
		String encrypted = cipher(oldKey, null).forSession(sessionSecret, BINDING).encrypt(TOKEN);
		Map<String, String> values = Map.of(SessionCipher.DEFAULT_KEY_SECRET, SessionCipher.generateKey(),
				SessionCipher.DEFAULT_KEY_SECRET + SessionCipher.PREVIOUS_KEY_SUFFIX, oldKey);
		Secrets secrets = (name) -> {
			String value = values.get(name);
			if (value == null) {
				throw new SecretNotFoundException(name);
			}
			return new Secret(name, value);
		};
		SessionCipher cipher = SessionCipher.fromSecrets(secrets, SessionCipher.DEFAULT_KEY_SECRET);
		assertEquals(TOKEN, cipher.forSession(sessionSecret, BINDING).decrypt(encrypted),
				"Should use previous key");

		// Previous key is optional
		Secrets currentOnly = (name) -> {
			if (!SessionCipher.DEFAULT_KEY_SECRET.equals(name)) {
				throw new SecretNotFoundException(name);
			}
			return new Secret(name, values.get(name));
		};
		SessionCipher.fromSecrets(currentOnly, SessionCipher.DEFAULT_KEY_SECRET);

		// Key is required
		assertThrows(SecretNotFoundException.class, () -> SessionCipher.fromSecrets((name) -> {
			throw new SecretNotFoundException(name);
		}, SessionCipher.DEFAULT_KEY_SECRET));
	}

	@Test
	public void toStringHidesKeys() {
		String key = SessionCipher.generateKey();
		String sessionSecret = sessionSecret();
		SessionCipher cipher = cipher(key, null);
		assertFalse(cipher.toString().contains(key));
		assertFalse(cipher.forSession(sessionSecret, BINDING).toString().contains(sessionSecret));
	}

}
