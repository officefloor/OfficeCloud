package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.net.URI;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests the issuer of tokens sign in expects when run locally, as a function
 * against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLoginIssuerTest {

	@Test
	public void emulatorNamesItsOwnAddress() {
		assertEquals("https://127.0.0.1:9497/us-east-1_abc",
				CognitoLoginManagedObjectSource.emulatorIssuer(URI.create("https://localhost:9497"), "us-east-1_abc"));
		assertEquals("https://127.0.0.1:9297/us-east-1_abc",
				CognitoLoginManagedObjectSource.emulatorIssuer(URI.create("https://127.0.0.1:9297"), "us-east-1_abc"));
	}

	@Test
	public void endpointFromEnvironment() {
		assertEquals(URI.create("https://localhost:9497"), CognitoLoginManagedObjectSource
				.environmentEndpoint(Map.of("AWS_ENDPOINT_URL", "https://localhost:9497")::get));
		assertEquals(URI.create("https://localhost:9001"),
				CognitoLoginManagedObjectSource.environmentEndpoint(Map.of("AWS_ENDPOINT_URL", "https://localhost:9497",
						"AWS_ENDPOINT_URL_COGNITO_IDENTITY_PROVIDER", "https://localhost:9001")::get));
		assertNull(CognitoLoginManagedObjectSource.environmentEndpoint(Map.<String, String>of()::get), "On AWS");
	}

}
