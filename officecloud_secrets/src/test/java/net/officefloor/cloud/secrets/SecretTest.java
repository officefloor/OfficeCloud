package net.officefloor.cloud.secrets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/**
 * Tests the {@link Secret}.
 *
 * @author Daniel Sagenschneider
 */
public class SecretTest {

	@Test
	public void revealsValue() {
		assertEquals("value", new Secret("name", "value").reveal());
	}

	@Test
	public void toStringHidesValue() {
		String text = new Secret("name", "value").toString();
		assertFalse(text.contains("value"), "Should not show value: " + text);
	}

	@Test
	public void parameterName() {
		assertEquals("/officecloud/db", ParameterStoreSecrets.getParameterName("/officecloud/", "db"));
		assertEquals("/app/db", ParameterStoreSecrets.getParameterName("/app", "db"));
		assertEquals("db", ParameterStoreSecrets.getParameterName("", "db"));
	}

}
