package net.officefloor.cloud.authentication.test;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import net.officefloor.cloud.authentication.CognitoHostedLogin;
import net.officefloor.cloud.authentication.CognitoLogin;
import net.officefloor.cloud.authentication.CognitoSessions;
import net.officefloor.cloud.authentication.LoginFailedException;
import net.officefloor.cloud.authentication.LoginTokens;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthFlowType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AuthenticationResultType;

/**
 * <p>
 * Stands in for Cognito's hosted sign in, which AWS Emulator does not serve.
 * <p>
 * Only the visit to Cognito and the provider is replaced. A test chooses the
 * user that the provider signs in with {@link #signInAt(String, String)},
 * which returns the address Cognito would send the browser back to. The code
 * it carries is exchanged for real tokens from the emulator for that user. The
 * <code>state</code>, PKCE and return address are checked as Cognito would.
 *
 * @author Daniel Sagenschneider
 */
public class LocalHostedLogin implements CognitoHostedLogin {

	/**
	 * Address of the stand in authorize endpoint.
	 */
	public static final String AUTHORIZE_ENDPOINT = "https://signin.local/oauth2/authorize";

	/**
	 * Code issued for a user.
	 */
	private static class IssuedCode {

		private final String username;

		private final String codeChallenge;

		private IssuedCode(String username, String codeChallenge) {
			this.username = username;
			this.codeChallenge = codeChallenge;
		}
	}

	/**
	 * Reads the query parameters of an address.
	 *
	 * @param url Address.
	 * @return Query parameters.
	 */
	public static Map<String, String> queryParameters(String url) {
		Map<String, String> parameters = new HashMap<>();
		String query = URI.create(url).getRawQuery();
		if (query != null) {
			for (String pair : query.split("&")) {
				int equals = pair.indexOf('=');
				parameters.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
						URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
			}
		}
		return parameters;
	}

	private final String authorizeEndpoint;

	private final Details details;

	private final Map<String, String> providerNames;

	private final CognitoIdentityProviderClient client;

	private final Function<String, String> passwords;

	private final Map<String, IssuedCode> codes = new ConcurrentHashMap<>();

	private final SecureRandom random = new SecureRandom();

	/**
	 * Instantiate.
	 *
	 * @param details       {@link CognitoHostedLogin.Details}.
	 * @param providerNames Names of the providers in the user pool, as keys.
	 * @param client        {@link CognitoIdentityProviderClient} to the emulator.
	 * @param passwords     Obtains the password of a test user, to obtain its
	 *                      tokens.
	 */
	public LocalHostedLogin(Details details, Map<String, String> providerNames, CognitoIdentityProviderClient client,
			Function<String, String> passwords) {
		this(AUTHORIZE_ENDPOINT, details, providerNames, client, passwords);
	}

	/**
	 * Instantiate, with the browser sent to a stand in sign in page, such as
	 * {@link LocalSignInPage}.
	 *
	 * @param authorizeEndpoint Address the browser is sent to, to sign in.
	 * @param details           {@link CognitoHostedLogin.Details}.
	 * @param providerNames     Names of the providers in the user pool, as keys.
	 * @param client            {@link CognitoIdentityProviderClient} to the
	 *                          emulator.
	 * @param passwords         Obtains the password of a test user, to obtain its
	 *                          tokens.
	 */
	public LocalHostedLogin(String authorizeEndpoint, Details details, Map<String, String> providerNames,
			CognitoIdentityProviderClient client, Function<String, String> passwords) {
		this.authorizeEndpoint = authorizeEndpoint;
		this.details = details;
		this.providerNames = providerNames;
		this.client = client;
		this.passwords = passwords;
	}

	/**
	 * Obtains the address the browser is sent to, to sign in.
	 *
	 * @return Address.
	 */
	public String getAuthorizeEndpoint() {
		return this.authorizeEndpoint;
	}

	/**
	 * Signs in at the provider as a test user.
	 *
	 * @param authorizeUrl Address the browser was sent to.
	 * @param username     Test user the provider signs in.
	 * @return Address Cognito returns the browser to, with the code and state.
	 */
	public String signInAt(String authorizeUrl, String username) {
		if (!authorizeUrl.startsWith(this.authorizeEndpoint + "?")) {
			throw new IllegalArgumentException("Not the stand in sign in address: " + authorizeUrl);
		}
		Map<String, String> parameters = queryParameters(authorizeUrl);
		check("code".equals(parameters.get("response_type")), "response_type must be code");
		check(this.details.getClientId().equals(parameters.get("client_id")), "client_id must be the app client");
		check(this.details.getCallbackUrl().equals(parameters.get("redirect_uri")),
				"redirect_uri must be the registered callback");
		check(this.providerNames.containsKey(parameters.get("identity_provider")),
				"identity_provider must be a provider of the user pool");
		check("S256".equals(parameters.get("code_challenge_method")), "PKCE must use S256");
		check(parameters.get("code_challenge") != null, "PKCE code_challenge required");
		check(parameters.get("state") != null, "state required");

		// Issue a code for the user
		byte[] bytes = new byte[32];
		this.random.nextBytes(bytes);
		String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		this.codes.put(code, new IssuedCode(username, parameters.get("code_challenge")));
		return this.details.getCallbackUrl() + "?code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
				+ "&state=" + URLEncoder.encode(parameters.get("state"), StandardCharsets.UTF_8);
	}

	private static void check(boolean isValid, String message) {
		if (!isValid) {
			throw new IllegalArgumentException(message);
		}
	}

	/*
	 * ==================== CognitoHostedLogin =====================
	 */

	@Override
	public String authorizeUrl(String providerName, String state, String codeChallenge) {
		return CognitoHostedLogin.authorizeUrl(this.authorizeEndpoint, this.details, providerName, state, codeChallenge);
	}

	@Override
	public LoginTokens exchange(String code, String codeVerifier, String clientSecret) throws LoginFailedException {

		// Code is used once only
		IssuedCode issued = (code == null) ? null : this.codes.remove(code);
		if (issued == null) {
			throw new LoginFailedException("Sign in failed", null);
		}

		// PKCE: the verifier must match the challenge
		String challenge = CognitoSessions.codeChallenge(codeVerifier);
		if (!MessageDigest.isEqual(challenge.getBytes(StandardCharsets.US_ASCII),
				issued.codeChallenge.getBytes(StandardCharsets.US_ASCII))) {
			throw new LoginFailedException("Sign in failed", null);
		}

		// Real tokens from the emulator for the user
		String password = this.passwords.apply(issued.username);
		if (password == null) {
			throw new LoginFailedException("Sign in failed", null);
		}
		String clientId = this.details.getClientId();
		AuthenticationResultType result = this.client.initiateAuth((request) -> request.clientId(clientId)
				.authFlow(AuthFlowType.USER_PASSWORD_AUTH)
				.authParameters(Map.of("USERNAME", issued.username, "PASSWORD", password, "SECRET_HASH",
						CognitoLogin.secretHash(issued.username, clientId, clientSecret))))
				.authenticationResult();
		return new LoginTokens(result.accessToken(), result.idToken(), result.refreshToken(), result.expiresIn());
	}

}
