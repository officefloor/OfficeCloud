package net.officefloor.cloud.authentication;

import java.net.URI;
import java.util.Optional;

import net.officefloor.frame.api.build.None;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.server.http.HttpException;
import net.officefloor.server.http.HttpHeader;
import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.HttpRequest;
import net.officefloor.server.http.HttpRequestCookie;
import net.officefloor.server.http.HttpResponse;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import net.officefloor.web.jwt.JwtClaimsManagedObjectSource;
import net.officefloor.web.jwt.JwtHttpAccessControl;
import net.officefloor.web.security.HttpAuthentication;
import net.officefloor.web.security.scheme.HttpAuthenticationImpl;
import net.officefloor.web.spi.security.AuthenticateContext;
import net.officefloor.web.spi.security.AuthenticationContext;
import net.officefloor.web.spi.security.ChallengeContext;
import net.officefloor.web.spi.security.HttpSecurity;
import net.officefloor.web.spi.security.HttpSecurityContext;
import net.officefloor.web.spi.security.HttpSecuritySource;
import net.officefloor.web.spi.security.HttpSecuritySourceContext;
import net.officefloor.web.spi.security.HttpSecuritySupportingManagedObject;
import net.officefloor.web.spi.security.LogoutContext;
import net.officefloor.web.spi.security.RatifyContext;
import net.officefloor.web.spi.security.impl.AbstractHttpSecuritySource;

/**
 * <p>
 * {@link HttpSecuritySource} for sign in sessions held on the server by
 * {@link CognitoSessions}.
 * <p>
 * The request carries only the session cookie. Requests that change data from
 * another site are refused, by checking the <code>Origin</code> header. The
 * signed in user's {@link CognitoClaims} can be injected, and Cognito groups
 * are the roles for {@link net.officefloor.web.security.HttpAccess}.
 *
 * @author Daniel Sagenschneider
 */
@SuppressWarnings("rawtypes")
public class CognitoSessionHttpSecuritySource
		extends AbstractHttpSecuritySource<HttpAuthentication<Void>, JwtHttpAccessControl, Void, CognitoSessionHttpSecuritySource.Dependencies, None>
		implements
		HttpSecurity<HttpAuthentication<Void>, JwtHttpAccessControl, Void, CognitoSessionHttpSecuritySource.Dependencies, None> {

	/**
	 * Dependency keys.
	 */
	public static enum Dependencies {
		SESSIONS
	}

	/**
	 * Obtains the session token from the request.
	 *
	 * @param request {@link HttpRequest}.
	 * @return Session token, or <code>null</code> if none.
	 */
	public static String getSessionToken(HttpRequest request) {
		HttpRequestCookie cookie = request.getCookies().getCookie(CognitoSessions.SESSION_COOKIE);
		if ((cookie == null) || (cookie.getValue() == null) || (cookie.getValue().isBlank())) {
			return null;
		}
		return cookie.getValue();
	}

	/**
	 * Sets the session cookie. It is <code>HttpOnly</code>, <code>Secure</code>
	 * and <code>SameSite=Strict</code>, so page scripts cannot read it and other
	 * sites cannot send it. It has <code>Path=/</code> and no
	 * <code>Domain</code>, as its <code>__Host-</code> name requires.
	 *
	 * @param response  {@link HttpResponse}.
	 * @param sessionToken Session token. Empty with a zero age to clear the cookie.
	 * @param maxAge    Age of the cookie in seconds.
	 */
	public static void setSessionCookie(HttpResponse response, String sessionToken, long maxAge) {
		response.getCookies().setCookie(CognitoSessions.SESSION_COOKIE, sessionToken, (cookie) -> cookie
				.setHttpOnly(true).setSecure(true).setPath("/").setMaxAge(maxAge).addExtension("SameSite=Strict"));
	}

	/**
	 * Determines if the request is from another site and would change data.
	 * Requests that only read, and requests without an <code>Origin</code>
	 * header, are allowed.
	 *
	 * @param request {@link HttpRequest}.
	 * @return <code>true</code> if from another site and would change data.
	 */
	public static boolean isCrossSiteChange(HttpRequest request) {

		// Only check requests that change data
		HttpMethod method = request.getMethod();
		if (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method) || HttpMethod.OPTIONS.equals(method)) {
			return false;
		}

		// Without an origin, the browser is on the same site
		HttpHeader origin = request.getHeaders().getHeader("Origin");
		if (origin == null) {
			return false;
		}

		// Origin must match the host
		HttpHeader host = request.getHeaders().getHeader("Host");
		if (host == null) {
			return true;
		}
		try {
			URI originUri = URI.create(origin.getValue().trim());
			String originHost = originUri.getHost();
			if (originHost == null) {
				return true; // such as "null"
			}
			String originAuthority = (originUri.getPort() < 0) ? originHost : originHost + ":" + originUri.getPort();
			return !originAuthority.equalsIgnoreCase(host.getValue().trim());
		} catch (IllegalArgumentException ex) {
			return true;
		}
	}

	/*
	 * ===================== HttpSecuritySource ======================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties
	}

	@Override
	@SuppressWarnings("unchecked")
	protected void loadMetaData(
			MetaDataContext<HttpAuthentication<Void>, JwtHttpAccessControl, Void, Dependencies, None> context)
			throws Exception {
		HttpSecuritySourceContext securityContext = context.getHttpSecuritySourceContext();
		context.setAuthenticationClass((Class) HttpAuthentication.class);
		context.setAccessControlClass(JwtHttpAccessControl.class);
		context.addDependency(Dependencies.SESSIONS, CognitoSessions.class);

		// Provide the signed in user's claims
		HttpSecuritySupportingManagedObject<JwtClaimsManagedObjectSource.Dependencies> claims = securityContext
				.addSupportingManagedObject("COGNITO_CLAIMS", new JwtClaimsManagedObjectSource(CognitoClaims.class),
						ManagedObjectScope.THREAD);
		claims.linkAccessControl(JwtClaimsManagedObjectSource.Dependencies.ACCESS_CONTROL);
	}

	@Override
	public HttpSecurity<HttpAuthentication<Void>, JwtHttpAccessControl, Void, Dependencies, None> sourceHttpSecurity(
			HttpSecurityContext context) throws HttpException {
		return this;
	}

	/*
	 * ======================= HttpSecurity ==========================
	 */

	@Override
	public HttpAuthentication<Void> createAuthentication(AuthenticationContext<JwtHttpAccessControl, Void> context) {
		return new HttpAuthenticationImpl<>(context, null);
	}

	@Override
	public boolean ratify(Void credentials, RatifyContext<JwtHttpAccessControl> context) {
		return getSessionToken(context.getConnection().getRequest()) != null;
	}

	@Override
	public void authenticate(Void credentials, AuthenticateContext<JwtHttpAccessControl, Dependencies, None> context)
			throws HttpException {
		ServerHttpConnection connection = context.getConnection();
		HttpRequest request = connection.getRequest();

		// Refuse changes from other sites
		if (isCrossSiteChange(request)) {
			return;
		}

		// Obtain the signed in user
		String sessionToken = getSessionToken(request);
		if (sessionToken == null) {
			return;
		}
		CognitoSessions sessions = (CognitoSessions) context.getObject(Dependencies.SESSIONS);
		Optional<CognitoSessions.SessionUser> user = sessions.authenticate(sessionToken);
		if (user.isEmpty()) {
			setSessionCookie(connection.getResponse(), "", 0);
			return;
		}

		// Signed in
		context.accessControlChange(new CognitoAccessControl(user.get().getClaims(), user.get().getGroups()), null);
	}

	@Override
	public void challenge(ChallengeContext<Dependencies, None> context) throws HttpException {
		HttpResponse response = context.getConnection().getResponse();
		response.setStatus(HttpStatus.UNAUTHORIZED);
		response.getHeaders().addHeader("Cache-Control", "no-store");
	}

	@Override
	public void logout(LogoutContext<Dependencies, None> context) throws HttpException {
		ServerHttpConnection connection = context.getConnection();
		String sessionToken = getSessionToken(connection.getRequest());
		if (sessionToken != null) {
			CognitoSessions sessions = (CognitoSessions) context.getObject(Dependencies.SESSIONS);
			sessions.end(sessionToken);
		}
		setSessionCookie(connection.getResponse(), "", 0);
	}

}
