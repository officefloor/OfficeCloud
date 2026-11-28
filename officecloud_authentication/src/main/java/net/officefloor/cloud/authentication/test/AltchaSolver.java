package net.officefloor.cloud.authentication.test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import net.officefloor.cloud.authentication.captcha.AltchaCaptcha;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Solves an ALTCHA challenge as the browser widget does, so tests can sign up.
 *
 * @author Daniel Sagenschneider
 */
public class AltchaSolver {

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Solves the challenge.
	 *
	 * @param challengeJson Challenge JSON, from <code>GET &lt;base&gt;/captcha</code>.
	 * @return Solution, to send as <code>captcha</code>.
	 */
	public static String solve(String challengeJson) {
		JsonNode challenge = mapper.readTree(challengeJson);
		String salt = challenge.path("salt").asString();
		String expected = challenge.path("challenge").asString();
		long max = challenge.path("maxnumber").asLong();
		for (long number = 0; number <= max; number++) {
			if (AltchaCaptcha.challenge(salt, number).equals(expected)) {
				Map<String, Object> payload = new LinkedHashMap<>();
				payload.put("algorithm", challenge.path("algorithm").asString());
				payload.put("challenge", expected);
				payload.put("number", number);
				payload.put("salt", salt);
				payload.put("signature", challenge.path("signature").asString());
				return Base64.getEncoder()
						.encodeToString(mapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8));
			}
		}
		throw new IllegalArgumentException("Challenge has no solution");
	}

	/**
	 * All access is static.
	 */
	private AltchaSolver() {
	}

}
