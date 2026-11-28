package net.officefloor.cloud.authentication.captcha;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.store.KeyValueStore;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * {@link Captcha} using ALTCHA (altcha.org, MIT licence): the browser finds a
 * number by trial, a small proof of work, and the server checks it with its own
 * key. No third party is involved and nothing about the visitor is sent
 * anywhere, so it is free and works offline.
 * <p>
 * Follows ALTCHA's version 1 challenge format, as read by its version 1
 * widget: <code>{"algorithm", "challenge", "maxnumber", "salt",
 * "signature"}</code>, where the challenge is the SHA 256 of the salt and the
 * number, and the signature is the HMAC SHA 256 of the challenge. The salt
 * carries the expiry. The solution is the base64 of
 * <code>{"algorithm", "challenge", "number", "salt", "signature"}</code>.
 * <p>
 * Each accepted solution is recorded in a {@link KeyValueStore} until it
 * expires, so it cannot be used again.
 *
 * @author Daniel Sagenschneider
 */
public class AltchaCaptcha implements Captcha {

	/**
	 * Default name of the secret holding the key.
	 */
	public static final String DEFAULT_KEY_SECRET = "captcha.key";

	/**
	 * Default largest number to find, as in ALTCHA. About a second of work in a
	 * browser at most.
	 */
	public static final int DEFAULT_MAX_NUMBER = 1_000_000;

	/**
	 * Default time a challenge may be solved and used in.
	 */
	public static final Duration DEFAULT_EXPIRY = Duration.ofMinutes(10);

	/**
	 * Prefix of the {@link KeyValueStore} key recording a used solution.
	 */
	public static final String USED_KEY_PREFIX = "captcha.";

	/**
	 * Only algorithm issued and accepted.
	 */
	private static final String ALGORITHM = "SHA-256";

	private static final ObjectMapper mapper = new ObjectMapper();

	private static final SecureRandom random = new SecureRandom();

	/**
	 * Generates a new key, for the secret.
	 *
	 * @return Key, base64 encoded.
	 */
	public static String generateKey() {
		byte[] key = new byte[32];
		random.nextBytes(key);
		return Base64.getEncoder().encodeToString(key);
	}

	/**
	 * Creates the challenge for a salt and number.
	 *
	 * @param salt   Salt.
	 * @param number Number.
	 * @return Challenge, in hex.
	 */
	public static String challenge(String salt, long number) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance(ALGORITHM)
					.digest((salt + number).getBytes(StandardCharsets.UTF_8)));
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to create challenge", ex);
		}
	}

	private final Secrets secrets;

	private final String keySecretName;

	private final KeyValueStore store;

	private final int maxNumber;

	private final Duration expiry;

	private final Clock clock;

	/**
	 * Instantiate.
	 *
	 * @param secrets       {@link Secrets} holding the key.
	 * @param keySecretName Name of the secret holding the key: 32 random bytes,
	 *                      base64 encoded. Read only when first used.
	 * @param store         {@link KeyValueStore} recording used solutions.
	 * @param maxNumber     Largest number to find.
	 * @param expiry        Time a challenge may be solved and used in.
	 * @param clock         {@link Clock}.
	 */
	public AltchaCaptcha(Secrets secrets, String keySecretName, KeyValueStore store, int maxNumber,
			Duration expiry, Clock clock) {
		this.secrets = secrets;
		this.keySecretName = keySecretName;
		this.store = store;
		this.maxNumber = maxNumber;
		this.expiry = expiry;
		this.clock = clock;
	}

	/**
	 * Signs the challenge with the key.
	 *
	 * @param challenge Challenge.
	 * @return Signature, in hex.
	 */
	private String sign(String challenge) {
		byte[] key;
		try {
			key = Base64.getDecoder().decode(this.secrets.getSecret(this.keySecretName).reveal());
		} catch (IllegalArgumentException ex) {
			throw new IllegalStateException("Secret " + this.keySecretName + " is not base64");
		}
		if (key.length < 32) {
			throw new IllegalStateException("Secret " + this.keySecretName + " must be at least 32 bytes");
		}
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			return HexFormat.of().formatHex(mac.doFinal(challenge.getBytes(StandardCharsets.UTF_8)));
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to sign challenge", ex);
		}
	}

	/**
	 * Reads the expiry from the salt.
	 *
	 * @param salt Salt.
	 * @return Expiry in seconds since the epoch, or <code>-1</code> if none.
	 */
	private static long expiresOf(String salt) {
		int query = salt.indexOf('?');
		if (query < 0) {
			return -1;
		}
		for (String parameter : salt.substring(query + 1).split("&")) {
			if (parameter.startsWith("expires=")) {
				try {
					return Long.parseLong(parameter.substring("expires=".length()));
				} catch (NumberFormatException ex) {
					return -1;
				}
			}
		}
		return -1;
	}

	/*
	 * ======================= Captcha =========================
	 */

	@Override
	public String createChallenge() {
		byte[] saltBytes = new byte[12];
		random.nextBytes(saltBytes);
		long expires = this.clock.instant().plus(this.expiry).getEpochSecond();
		String salt = HexFormat.of().formatHex(saltBytes) + "?expires=" + expires + "&";
		long number = random.nextInt(this.maxNumber + 1);
		String challenge = challenge(salt, number);
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("algorithm", ALGORITHM);
		json.put("challenge", challenge);
		json.put("maxnumber", this.maxNumber);
		json.put("salt", salt);
		json.put("signature", this.sign(challenge));
		return mapper.writeValueAsString(json);
	}

	@Override
	public boolean verify(String solution) {
		if ((solution == null) || solution.isBlank() || (solution.length() > 2048)) {
			return false;
		}

		// Read the solution
		JsonNode payload;
		try {
			payload = mapper.readTree(Base64.getDecoder().decode(solution.trim()));
		} catch (RuntimeException ex) {
			return false;
		}
		if ((payload == null) || !payload.isObject() || !ALGORITHM.equals(payload.path("algorithm").asString(""))
				|| !payload.path("number").isIntegralNumber()) {
			return false;
		}
		long number = payload.path("number").asLong();
		String salt = payload.path("salt").asString("");
		String challenge = payload.path("challenge").asString("");
		String signature = payload.path("signature").asString("");
		if ((number < 0) || (number > this.maxNumber)) {
			return false;
		}

		// Not expired (and was issued with an expiry)
		long expires = expiresOf(salt);
		long now = this.clock.instant().getEpochSecond();
		if ((expires <= now) || (expires > now + this.expiry.getSeconds())) {
			return false;
		}

		// Solved, and issued by this server
		if (!MessageDigest.isEqual(challenge(salt, number).getBytes(StandardCharsets.US_ASCII),
				challenge.getBytes(StandardCharsets.US_ASCII))) {
			return false;
		}
		if (!MessageDigest.isEqual(this.sign(challenge).getBytes(StandardCharsets.US_ASCII),
				signature.getBytes(StandardCharsets.US_ASCII))) {
			return false;
		}

		// Used once only
		return this.store.putIfAbsent(USED_KEY_PREFIX + signature, Map.of(), Instant.ofEpochSecond(expires));
	}

	/*
	 * ======================= Object ===========================
	 */

	@Override
	public String toString() {
		return "AltchaCaptcha[" + this.keySecretName + "=****]";
	}

}
