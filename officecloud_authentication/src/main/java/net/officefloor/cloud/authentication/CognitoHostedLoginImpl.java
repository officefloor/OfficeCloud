package net.officefloor.cloud.authentication;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@link CognitoHostedLogin} through the user pool domain's
 * <code>/oauth2/authorize</code> and <code>/oauth2/token</code> endpoints.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoHostedLoginImpl implements CognitoHostedLogin {

	/**
	 * Reads JSON.
	 */
	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Encodes a form value.
	 *
	 * @param value Value.
	 * @return Encoded value.
	 */
	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	/**
	 * {@link CognitoHostedLogin.Details}.
	 */
	private final Details details;

	/**
	 * {@link HttpClient}.
	 */
	private final HttpClient client;

	/**
	 * Instantiate.
	 *
	 * @param details {@link CognitoHostedLogin.Details}.
	 */
	public CognitoHostedLoginImpl(Details details) {
		this.details = details;
		this.client = HttpClient.newBuilder().sslContext(details.getSslContext())
				.connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
	}

	/*
	 * ==================== CognitoHostedLogin =====================
	 */

	@Override
	public String authorizeUrl(String providerName, String state, String codeChallenge) {
		return CognitoHostedLogin.authorizeUrl(this.details.getDomainUrl() + "/oauth2/authorize", this.details,
				providerName, state, codeChallenge);
	}

	@Override
	public LoginTokens exchange(String code, String codeVerifier, String clientSecret) throws LoginFailedException {

		// Client authenticates with its secret, as HTTP basic (RFC 6749 2.3.1)
		String clientId = this.details.getClientId();
		String basic = Base64.getEncoder()
				.encodeToString((encode(clientId) + ":" + encode(clientSecret)).getBytes(StandardCharsets.UTF_8));
		String form = "grant_type=authorization_code&client_id=" + encode(clientId) + "&code=" + encode(code)
				+ "&redirect_uri=" + encode(this.details.getCallbackUrl()) + "&code_verifier=" + encode(codeVerifier);
		HttpRequest request = HttpRequest.newBuilder(URI.create(this.details.getDomainUrl() + "/oauth2/token"))
				.timeout(Duration.ofSeconds(10)).header("Content-Type", "application/x-www-form-urlencoded")
				.header("Authorization", "Basic " + basic).POST(HttpRequest.BodyPublishers.ofString(form)).build();

		// Exchange the code
		HttpResponse<String> response;
		try {
			response = this.client.send(request, HttpResponse.BodyHandlers.ofString());
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted signing in", ex);
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to reach Cognito to sign in", ex);
		}

		// A refused code is a failed sign in (RFC 6749 5.2)
		if ((response.statusCode() == 400) || (response.statusCode() == 401)) {
			throw new LoginFailedException("Sign in failed", null);
		}
		if (response.statusCode() != 200) {
			throw new IllegalStateException("Cognito sign in answered with status " + response.statusCode());
		}
		JsonNode body = mapper.readTree(response.body());
		String accessToken = body.path("access_token").asString(null);
		String idToken = body.path("id_token").asString(null);
		String refreshToken = body.path("refresh_token").asString(null);
		if ((accessToken == null) || (idToken == null) || (refreshToken == null)) {
			throw new LoginFailedException("Sign in gave no tokens", null);
		}
		return new LoginTokens(accessToken, idToken, refreshToken, body.path("expires_in").asInt(0));
	}

	/*
	 * ======================= Object ===========================
	 */

	@Override
	public String toString() {
		return "CognitoHostedLogin[" + this.details.getDomainUrl() + "]";
	}

}
