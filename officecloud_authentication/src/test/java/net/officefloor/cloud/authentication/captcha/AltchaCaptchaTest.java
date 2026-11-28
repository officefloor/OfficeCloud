package net.officefloor.cloud.authentication.captcha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import net.officefloor.cloud.authentication.test.AltchaSolver;
import net.officefloor.cloud.secrets.Secret;
import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.store.KeyValueStore;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tests the {@link AltchaCaptcha}.
 *
 * @author Daniel Sagenschneider
 */
public class AltchaCaptchaTest {

	private static final ObjectMapper mapper = new ObjectMapper();

	private static final Instant NOW = Instant.parse("2026-11-28T00:00:00Z");

	private final String key = AltchaCaptcha.generateKey();

	private final Secrets secrets = (name) -> new Secret(name, this.key);

	private final Map<String, Instant> used = new HashMap<>();

	private final KeyValueStore store = new KeyValueStore() {

		@Override
		public Optional<Map<String, String>> get(String key) {
			return Optional.empty();
		}

		@Override
		public boolean putIfAbsent(String key, Map<String, String> values, Instant expiresAt) {
			return used.putIfAbsent(key, expiresAt) == null;
		}

		@Override
		public void put(String key, Map<String, String> values, Instant expiresAt) {
		}

		@Override
		public boolean replace(String key, Map<String, String> values, Instant expiresAt) {
			return false;
		}

		@Override
		public void delete(String key) {
		}
	};

	private AltchaCaptcha captcha(Instant now) {
		return new AltchaCaptcha(this.secrets, AltchaCaptcha.DEFAULT_KEY_SECRET, this.store, 10_000,
				AltchaCaptcha.DEFAULT_EXPIRY, Clock.fixed(now, ZoneOffset.UTC));
	}

	private static String change(String solution, String field, Object value) {
		ObjectNode payload = (ObjectNode) mapper.readTree(Base64.getDecoder().decode(solution));
		if (value instanceof Long) {
			payload.put(field, (Long) value);
		} else {
			payload.put(field, (String) value);
		}
		return Base64.getEncoder().encodeToString(mapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8));
	}

	@Test
	public void solvedOnce() {
		AltchaCaptcha captcha = this.captcha(NOW);
		String solution = AltchaSolver.solve(captcha.createChallenge());
		assertTrue(captcha.verify(solution));
		assertFalse(captcha.verify(solution), "Used once only");
		assertEquals(1, this.used.size());
		assertEquals(NOW.plus(AltchaCaptcha.DEFAULT_EXPIRY), this.used.values().iterator().next(),
				"Remembered until it expires");
	}

	@Test
	public void expires() {
		String solution = AltchaSolver.solve(this.captcha(NOW).createChallenge());
		assertFalse(this.captcha(NOW.plus(AltchaCaptcha.DEFAULT_EXPIRY)).verify(solution));
		assertTrue(this.captcha(NOW.plus(AltchaCaptcha.DEFAULT_EXPIRY).minusSeconds(1)).verify(solution));
	}

	@Test
	public void changedSolutionRefused() {
		AltchaCaptcha captcha = this.captcha(NOW);
		String solution = AltchaSolver.solve(captcha.createChallenge());
		long number = mapper.readTree(Base64.getDecoder().decode(solution)).path("number").asLong();
		assertFalse(captcha.verify(change(solution, "number", number + 1)), "Wrong number");
		assertFalse(captcha.verify(change(solution, "signature", "00" + "ab".repeat(31))), "Not signed by us");
		assertFalse(captcha.verify(change(solution, "algorithm", "SHA-1")), "Only SHA-256");
		assertFalse(captcha.verify(change(solution, "number", -1L)));
		assertFalse(captcha.verify(change(solution, "number", 10_001L)), "Beyond max number");
		assertTrue(captcha.verify(solution), "Original still accepted");
	}

	@Test
	public void longerExpiryRefused() {
		// A salt claiming a later expiry than issued changes the challenge, so
		// fails; but even one signed by a leaked key cannot outlast the expiry
		AltchaCaptcha captcha = this.captcha(NOW);
		String salt = "abc?expires=" + NOW.plus(Duration.ofDays(1)).getEpochSecond() + "&";
		assertFalse(captcha.verify(forge(salt, 5)));
	}

	private String forge(String salt, long number) {
		// Signed with the real key, as if the key leaked
		AltchaCaptcha issuer = this.captcha(NOW);
		String challengeJson = issuer.createChallenge();
		ObjectNode challenge = (ObjectNode) mapper.readTree(challengeJson);
		String hash = AltchaCaptcha.challenge(salt, number);
		challenge.put("salt", salt);
		challenge.put("challenge", hash);
		challenge.put("maxnumber", 10);
		String signed = AltchaSolver.solve(mapper.writeValueAsString(challenge));
		// Signature over the forged challenge
		return change(signed, "signature", signatureOf(hash));
	}

	private String signatureOf(String challenge) {
		try {
			javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
			mac.init(new javax.crypto.spec.SecretKeySpec(Base64.getDecoder().decode(this.key), "HmacSHA256"));
			return java.util.HexFormat.of().formatHex(mac.doFinal(challenge.getBytes(StandardCharsets.UTF_8)));
		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	@Test
	public void notSolutions() {
		AltchaCaptcha captcha = this.captcha(NOW);
		assertFalse(captcha.verify(null));
		assertFalse(captcha.verify(""));
		assertFalse(captcha.verify("not base64!"));
		assertFalse(captcha.verify(Base64.getEncoder().encodeToString("[1]".getBytes())));
		assertFalse(captcha.verify("A".repeat(3000)));
	}

	@Test
	public void keyMustBeLongEnough() {
		Secrets shortKey = (name) -> new Secret(name, Base64.getEncoder().encodeToString(new byte[8]));
		AltchaCaptcha captcha = new AltchaCaptcha(shortKey, "captcha.key", this.store, 10_000,
				AltchaCaptcha.DEFAULT_EXPIRY, Clock.fixed(NOW, ZoneOffset.UTC));
		IllegalStateException ex = assertThrows(IllegalStateException.class, () -> captcha.createChallenge());
		assertTrue(ex.getMessage().contains("captcha.key"), "Names the secret");
	}

	@Test
	public void toStringHidesKey() {
		assertFalse(this.captcha(NOW).toString().contains(this.key));
	}

}
