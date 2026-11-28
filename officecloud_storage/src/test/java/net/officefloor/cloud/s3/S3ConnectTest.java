package net.officefloor.cloud.s3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.net.URI;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests {@link S3Connect} finding an endpoint from the environment.
 *
 * @author Daniel Sagenschneider
 */
public class S3ConnectTest {

	@Test
	public void awsAsNormal() {
		assertNull(S3Connect.environmentEndpoint(Map.<String, String>of()::get));
		assertNull(S3Connect.environmentEndpoint(Map.of("AWS_ENDPOINT_URL", " ")::get));
	}

	@Test
	public void sharedEndpoint() {
		assertEquals(URI.create("https://localhost:9297"),
				S3Connect.environmentEndpoint(Map.of("AWS_ENDPOINT_URL", "https://localhost:9297")::get));
	}

	@Test
	public void s3EndpointFirst() {
		assertEquals(URI.create("https://localhost:9300"), S3Connect.environmentEndpoint(
				Map.of("AWS_ENDPOINT_URL", "https://localhost:9297", "AWS_ENDPOINT_URL_S3", "https://localhost:9300")::get));
	}

}
