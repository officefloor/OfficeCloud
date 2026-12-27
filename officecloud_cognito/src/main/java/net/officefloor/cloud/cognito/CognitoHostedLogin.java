package net.officefloor.cloud.cognito;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import javax.net.ssl.SSLContext;

/**
 * <p>
 * Cognito's hosted sign in, used to sign in through a third party such as
 * Google: the page the browser is sent to, and the exchange of the code it
 * returns with for tokens.
 * <p>
 * AWS Emulator serves neither, so tests replace this through
 * {@link CognitoConnect.Connection}.
 *
 * @author Daniel Sagenschneider
 */
public interface CognitoHostedLogin {

	/**
	 * Details of the hosted sign in.
	 */
	public static class Details {

		private final String domainUrl;

		private final String clientId;

		private final String callbackUrl;

		private final SSLContext sslContext;

		/**
		 * Instantiate.
		 *
		 * @param domainUrl   Address of the user pool domain, such as
		 *                    <code>https://example.auth.us-east-1.amazoncognito.com</code>.
		 * @param clientId    App client identifier.
		 * @param callbackUrl Address Cognito returns the browser to, registered
		 *                    with the app client.
		 * @param sslContext  {@link SSLContext} to call the token endpoint.
		 */
		public Details(String domainUrl, String clientId, String callbackUrl, SSLContext sslContext) {
			this.domainUrl = domainUrl.endsWith("/") ? domainUrl.substring(0, domainUrl.length() - 1) : domainUrl;
			this.clientId = clientId;
			this.callbackUrl = callbackUrl;
			this.sslContext = sslContext;
		}

		/**
		 * Obtains the address of the user pool domain.
		 *
		 * @return Address of the user pool domain.
		 */
		public String getDomainUrl() {
			return this.domainUrl;
		}

		/**
		 * Obtains the app client identifier.
		 *
		 * @return App client identifier.
		 */
		public String getClientId() {
			return this.clientId;
		}

		/**
		 * Obtains the address Cognito returns the browser to.
		 *
		 * @return Callback address.
		 */
		public String getCallbackUrl() {
			return this.callbackUrl;
		}

		/**
		 * Obtains the {@link SSLContext} to call the token endpoint.
		 *
		 * @return {@link SSLContext}.
		 */
		public SSLContext getSslContext() {
			return this.sslContext;
		}
	}

	/**
	 * Creates the {@link CognitoHostedLogin}.
	 */
	@FunctionalInterface
	public static interface Factory {

		/**
		 * Creates the {@link CognitoHostedLogin}.
		 *
		 * @param details {@link Details}.
		 * @return {@link CognitoHostedLogin}.
		 */
		CognitoHostedLogin create(Details details);
	}

	/**
	 * Scopes asked of Cognito, for the person's email, name and phone in the ID
	 * token.
	 */
	public static final String SCOPES = "openid email profile phone";

	/**
	 * Creates the address of Cognito's authorize endpoint.
	 *
	 * @param authorizeEndpoint Address of the authorize endpoint.
	 * @param details           {@link Details}.
	 * @param providerName      Name of the provider in the user pool.
	 * @param state             Random value returned unchanged, to tie the return
	 *                          to this browser.
	 * @param codeChallenge     PKCE code challenge, made with SHA 256.
	 * @return Address to send the browser to.
	 */
	public static String authorizeUrl(String authorizeEndpoint, Details details, String providerName, String state,
			String codeChallenge) {
		Map<String, String> parameters = new LinkedHashMap<>();
		parameters.put("response_type", "code");
		parameters.put("client_id", details.getClientId());
		parameters.put("redirect_uri", details.getCallbackUrl());
		parameters.put("identity_provider", providerName);
		parameters.put("scope", SCOPES);
		parameters.put("state", state);
		parameters.put("code_challenge", codeChallenge);
		parameters.put("code_challenge_method", "S256");
		return authorizeEndpoint + "?" + parameters.entrySet().stream()
				.map((entry) -> entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
				.collect(Collectors.joining("&"));
	}

	/**
	 * Obtains the address to send the browser to, to sign in through the
	 * provider.
	 *
	 * @param providerName  Name of the provider in the user pool, such as
	 *                      <code>Google</code>.
	 * @param state         Random value returned unchanged, to tie the return to
	 *                      this browser.
	 * @param codeChallenge PKCE code challenge, made with SHA 256.
	 * @return Address to send the browser to.
	 */
	String authorizeUrl(String providerName, String state, String codeChallenge);

	/**
	 * Exchanges the code the browser returned with for tokens.
	 *
	 * @param code         Code.
	 * @param codeVerifier PKCE code verifier.
	 * @param clientSecret App client secret.
	 * @return {@link LoginTokens}.
	 * @throws LoginFailedException If the code is refused.
	 */
	LoginTokens exchange(String code, String codeVerifier, String clientSecret) throws LoginFailedException;

}
