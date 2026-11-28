package net.officefloor.cloud.authentication;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import net.officefloor.server.http.HttpHeader;
import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.HttpRequest;

/**
 * <p>
 * Refuses requests from other sites that would change data, against cross site
 * request forgery. Works with the session cookie's <code>SameSite=Strict</code>.
 * <p>
 * Requests that only read are allowed. For the rest:
 * <ol>
 * <li>If the browser sends <code>Sec-Fetch-Site</code>, which page scripts
 * cannot change, only <code>same-origin</code> and <code>none</code> (typed by
 * the user) are allowed.</li>
 * <li>Otherwise a request without an <code>Origin</code> is allowed, as it is
 * not from a browser on another site.</li>
 * <li>Otherwise the <code>Origin</code> must be one of the application's
 * origins. If none are configured, it must match the <code>Host</code>. Behind
 * CloudFront the <code>Host</code> is the origin server's own name, so the
 * application's origins must then be configured.</li>
 * </ol>
 *
 * @author Daniel Sagenschneider
 */
public class CrossSiteCheck {

	/**
	 * Normalises an origin to <code>scheme://host[:port]</code>, in lower case,
	 * without a default port.
	 *
	 * @param origin Origin.
	 * @return Normalised origin, or <code>null</code> if not a valid origin.
	 */
	public static String normaliseOrigin(String origin) {
		if (origin == null) {
			return null;
		}
		try {
			URI uri = URI.create(origin.trim());
			String scheme = uri.getScheme();
			String host = uri.getHost();
			if ((scheme == null) || (host == null) || ((uri.getPath() != null) && (uri.getPath().length() > 1))
					|| (uri.getQuery() != null) || (uri.getFragment() != null) || (uri.getUserInfo() != null)) {
				return null;
			}
			scheme = scheme.toLowerCase(Locale.ROOT);
			int port = uri.getPort();
			boolean isDefaultPort = (port < 0) || ("https".equals(scheme) && (port == 443))
					|| ("http".equals(scheme) && (port == 80));
			return scheme + "://" + host.toLowerCase(Locale.ROOT) + (isDefaultPort ? "" : ":" + port);
		} catch (IllegalArgumentException ex) {
			return null;
		}
	}

	/**
	 * Parses the application's origins.
	 *
	 * @param origins Origins, separated by commas. May be <code>null</code> or
	 *                blank for none.
	 * @return Normalised origins.
	 * @throws IllegalArgumentException If an origin is not valid.
	 */
	public static Set<String> parseOrigins(String origins) throws IllegalArgumentException {
		Set<String> parsed = new LinkedHashSet<>();
		if (origins != null) {
			for (String origin : origins.split(",")) {
				if (origin.isBlank()) {
					continue;
				}
				String normalised = normaliseOrigin(origin);
				if (normalised == null) {
					throw new IllegalArgumentException(
							"Origin '" + origin.trim() + "' must be in the form https://host or https://host:port");
				}
				parsed.add(normalised);
			}
		}
		return Collections.unmodifiableSet(parsed);
	}

	/**
	 * The application's origins. Empty to compare with the <code>Host</code>.
	 */
	private final Set<String> origins;

	/**
	 * Instantiate.
	 *
	 * @param origins The application's normalised origins. Empty to compare with
	 *                the <code>Host</code>.
	 */
	public CrossSiteCheck(Set<String> origins) {
		this.origins = origins;
	}

	/**
	 * Determines if the request is from another site and would change data.
	 *
	 * @param request {@link HttpRequest}.
	 * @return <code>true</code> if from another site and would change data.
	 */
	public boolean isCrossSiteChange(HttpRequest request) {

		// Only check requests that change data
		HttpMethod method = request.getMethod();
		if (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method) || HttpMethod.OPTIONS.equals(method)) {
			return false;
		}

		// Browser's own statement of where the request is from
		HttpHeader fetchSite = request.getHeaders().getHeader("Sec-Fetch-Site");
		if (fetchSite != null) {
			String site = fetchSite.getValue().trim().toLowerCase(Locale.ROOT);
			return !("same-origin".equals(site) || "none".equals(site));
		}

		// Without an origin, not a browser on another site
		HttpHeader originHeader = request.getHeaders().getHeader("Origin");
		if (originHeader == null) {
			return false;
		}
		String origin = normaliseOrigin(originHeader.getValue());
		if (origin == null) {
			return true; // such as "null"
		}

		// Origin must be the application's
		if (!this.origins.isEmpty()) {
			return !this.origins.contains(origin);
		}

		// Otherwise must match the host
		HttpHeader host = request.getHeaders().getHeader("Host");
		if (host == null) {
			return true;
		}
		String authority = origin.substring(origin.indexOf("://") + "://".length());
		String hostValue = host.getValue().trim().toLowerCase(Locale.ROOT);
		return !(authority.equals(hostValue) || (authority + ":443").equals(hostValue)
				|| (authority + ":80").equals(hostValue));
	}

	@Override
	public String toString() {
		return "CrossSiteCheck" + (this.origins.isEmpty() ? "[Host]" : this.origins);
	}

}
