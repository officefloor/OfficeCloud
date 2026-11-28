package net.officefloor.cloud.authentication.test;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * <p>
 * Creates authenticator app codes (RFC 6238, with SHA 1, 6 digits and 30
 * second steps), so tests can sign in as a user with MFA turned on.
 * <p>
 * Cognito refuses a code already used, so a second code within the same 30
 * seconds is taken from the next step with {@link #nextCode(String)}.
 *
 * @author Daniel Sagenschneider
 */
public class Totp {

	/**
	 * Seconds in one step.
	 */
	public static final int STEP_SECONDS = 30;

	/**
	 * Creates the code for now.
	 *
	 * @param secret Secret, in base32, as given to the authenticator app.
	 * @return Code.
	 */
	public static String code(String secret) {
		return code(secret, Instant.now());
	}

	/**
	 * Creates the code for the next step, which Cognito accepts as within the
	 * allowed drift.
	 *
	 * @param secret Secret, in base32.
	 * @return Code.
	 */
	public static String nextCode(String secret) {
		return code(secret, Instant.now().plusSeconds(STEP_SECONDS));
	}

	/**
	 * Creates the code for a time.
	 *
	 * @param secret Secret, in base32.
	 * @param time   Time.
	 * @return Code.
	 */
	public static String code(String secret, Instant time) {
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(base32(secret), "HmacSHA1"));
			byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(time.getEpochSecond() / STEP_SECONDS).array());
			int offset = hash[hash.length - 1] & 0x0f;
			int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
					| ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
			return String.format("%06d", binary % 1_000_000);
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to create authenticator code", ex);
		}
	}

	/**
	 * Decodes base32 (RFC 4648).
	 *
	 * @param value Base32 value.
	 * @return Bytes.
	 */
	static byte[] base32(String value) {
		String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
		String clean = value.replace("=", "").replace(" ", "").toUpperCase(Locale.ROOT);
		ByteBuffer bytes = ByteBuffer.allocate(clean.length() * 5 / 8);
		int buffer = 0;
		int bits = 0;
		for (char character : clean.toCharArray()) {
			int index = alphabet.indexOf(character);
			if (index < 0) {
				throw new IllegalArgumentException("Not base32");
			}
			buffer = (buffer << 5) | index;
			bits += 5;
			if (bits >= 8) {
				bytes.put((byte) (buffer >> (bits - 8)));
				bits -= 8;
			}
		}
		return bytes.array();
	}

	/**
	 * All access is static.
	 */
	private Totp() {
	}

}
