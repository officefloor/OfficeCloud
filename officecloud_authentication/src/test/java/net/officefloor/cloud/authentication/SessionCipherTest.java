package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

	private static SessionCipher cipher(String key, String previousKey) {
		return new SessionCipher(new SessionCipher.Key("key", key),
				(previousKey == null) ? null : new SessionCipher.Key("previous", previousKey));
	}

	@Test
	public void roundTrip() {
		SessionCipher cipher = cipher(SessionCipher.generateKey(), null);
		String encrypted = cipher.encrypt(TOKEN, "session");
		assertFalse(encrypted.contains("eyJ"), "Should not be readable: " + encrypted);
		assertEquals(TOKEN, cipher.decrypt(encrypted, "session"));
	}

	@Test
	public void differentEachTime() {
		SessionCipher cipher = cipher(SessionCipher.generateKey(), null);
		assertNotEquals(cipher.encrypt(TOKEN, "session"), cipher.encrypt(TOKEN, "session"));
	}

	@Test
	public void boundToSession() {
		SessionCipher cipher = cipher(SessionCipher.generateKey(), null);
		String encrypted = cipher.encrypt(TOKEN, "session");
		assertThrows(IllegalArgumentException.class, () -> cipher.decrypt(encrypted, "other-session"));
	}

	@Test
	public void changedValueRefused() {
		SessionCipher cipher = cipher(SessionCipher.generateKey(), null);
		String encrypted = cipher.encrypt(TOKEN, "session");
		char last = encrypted.charAt(encrypted.length() - 1);
		String changed = encrypted.substring(0, encrypted.length() - 1) + (last == 'A' ? 'B' : 'A');
		assertThrows(IllegalArgumentException.class, () -> cipher.decrypt(changed, "session"));
		assertThrows(IllegalArgumentException.class, () -> cipher.decrypt(TOKEN, "session"));
		assertThrows(IllegalArgumentException.class, () -> cipher.decrypt(null, "session"));
		assertThrows(IllegalArgumentException.class, () -> cipher.decrypt("v1.AAAA", "session"));
	}

	@Test
	public void previousKeyStillDecrypts() {
		String oldKey = SessionCipher.generateKey();
		String encrypted = cipher(oldKey, null).encrypt(TOKEN, "session");

		// After the key changes, with the old key as previous
		SessionCipher rotated = cipher(SessionCipher.generateKey(), oldKey);
		assertEquals(TOKEN, rotated.decrypt(encrypted, "session"));

		// New values use the new key, which the old cipher cannot read
		String reEncrypted = rotated.encrypt(TOKEN, "session");
		assertThrows(IllegalArgumentException.class, () -> cipher(oldKey, null).decrypt(reEncrypted, "session"));
	}

	@Test
	public void removedKeyRefused() {
		String encrypted = cipher(SessionCipher.generateKey(), null).encrypt(TOKEN, "session");
		assertThrows(IllegalArgumentException.class,
				() -> cipher(SessionCipher.generateKey(), null).decrypt(encrypted, "session"));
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
		String encrypted = cipher(oldKey, null).encrypt(TOKEN, "session");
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
		assertEquals(TOKEN, cipher.decrypt(encrypted, "session"), "Should use previous key");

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
		assertFalse(cipher(key, null).toString().contains(key));
	}

}
