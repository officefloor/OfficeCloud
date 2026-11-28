package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.mock.MockHttpRequestBuilder;
import net.officefloor.server.http.mock.MockHttpServer;

/**
 * Tests the {@link CrossSiteCheck}.
 *
 * @author Daniel Sagenschneider
 */
public class CrossSiteCheckTest {

	private static final String APP = "app.example.com";

	private static final String FUNCTION = "abc123.lambda-url.us-east-1.on.aws";

	private static final CrossSiteCheck byHost = new CrossSiteCheck(Set.of());

	private static final CrossSiteCheck byOrigins = new CrossSiteCheck(
			CrossSiteCheck.parseOrigins("https://" + APP + ", http://localhost:5173"));

	private static MockHttpRequestBuilder post() {
		return MockHttpServer.mockRequest("/").method(HttpMethod.POST);
	}

	private static boolean isCrossSite(CrossSiteCheck check, MockHttpRequestBuilder request) {
		return check.isCrossSiteChange(request.build());
	}

	@Test
	public void readingAllowed() {
		MockHttpRequestBuilder get = MockHttpServer.mockRequest("/").header("Origin", "https://evil.example")
				.header("Sec-Fetch-Site", "cross-site");
		assertFalse(isCrossSite(byOrigins, get));
		assertFalse(isCrossSite(byHost, get));
	}

	@Test
	public void noOriginAllowed() {
		assertFalse(isCrossSite(byOrigins, post()), "Not a browser on another site");
	}

	@Test
	public void fetchSite() {
		assertFalse(isCrossSite(byOrigins, post().header("Sec-Fetch-Site", "same-origin")));
		assertFalse(isCrossSite(byOrigins, post().header("Sec-Fetch-Site", "none")), "Typed by the user");
		assertTrue(isCrossSite(byOrigins, post().header("Sec-Fetch-Site", "same-site")), "Sibling site");
		assertTrue(isCrossSite(byOrigins, post().header("Sec-Fetch-Site", "cross-site")));

		// Takes precedence over a matching origin
		assertTrue(isCrossSite(byOrigins,
				post().header("Sec-Fetch-Site", "cross-site").header("Origin", "https://" + APP)));
	}

	@Test
	public void configuredOrigins() {
		assertFalse(isCrossSite(byOrigins, post().header("Host", FUNCTION).header("Origin", "https://" + APP)),
				"Behind CloudFront the Host differs");
		assertFalse(isCrossSite(byOrigins, post().header("Origin", "HTTPS://APP.example.com:443")),
				"Case and default port do not matter");
		assertFalse(isCrossSite(byOrigins, post().header("Origin", "http://localhost:5173")));
		assertTrue(isCrossSite(byOrigins, post().header("Host", APP).header("Origin", "https://evil.example")));
		assertTrue(isCrossSite(byOrigins, post().header("Host", FUNCTION).header("Origin", "https://" + FUNCTION)),
				"Matching the Host is not enough once origins are configured");
		assertTrue(isCrossSite(byOrigins, post().header("Origin", "http://" + APP)), "Scheme must match");
		assertTrue(isCrossSite(byOrigins, post().header("Origin", "null")));
	}

	@Test
	public void hostWhenNoOrigins() {
		assertFalse(isCrossSite(byHost, post().header("Host", APP).header("Origin", "https://" + APP)));
		assertFalse(isCrossSite(byHost, post().header("Host", "localhost:5173").header("Origin", "http://localhost:5173")));
		assertFalse(isCrossSite(byHost, post().header("Host", APP + ":443").header("Origin", "https://" + APP)));
		assertTrue(isCrossSite(byHost, post().header("Host", APP).header("Origin", "https://evil.example")));
		assertTrue(isCrossSite(byHost, post().header("Origin", "https://" + APP)), "No Host");
		assertTrue(isCrossSite(byHost, post().header("Host", APP).header("Origin", "null")));
	}

	@Test
	public void normaliseOrigin() {
		assertEquals("https://app.example.com", CrossSiteCheck.normaliseOrigin("https://App.Example.com:443"));
		assertEquals("http://localhost:5173", CrossSiteCheck.normaliseOrigin("http://localhost:5173"));
		assertEquals("https://app.example.com", CrossSiteCheck.normaliseOrigin("https://app.example.com/"));
		assertNull(CrossSiteCheck.normaliseOrigin("null"));
		assertNull(CrossSiteCheck.normaliseOrigin("https://app.example.com/path"));
		assertNull(CrossSiteCheck.normaliseOrigin("app.example.com"));
		assertNull(CrossSiteCheck.normaliseOrigin(null));
	}

	@Test
	public void invalidConfiguredOrigin() {
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> CrossSiteCheck.parseOrigins("https://app.example.com/login"));
		assertTrue(ex.getMessage().contains("https://app.example.com/login"), ex.getMessage());
		assertEquals(Set.of(), CrossSiteCheck.parseOrigins(null));
		assertEquals(Set.of(), CrossSiteCheck.parseOrigins(" "));
	}

}
