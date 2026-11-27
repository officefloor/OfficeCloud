package net.officefloor.cloud.authentication;

/**
 * <p>
 * Tokens from signing in.
 * <p>
 * Send the access token as <code>Authorization: Bearer &lt;token&gt;</code>.
 * Keep the refresh token private to get new tokens. The tokens never appear in
 * {@link #toString()}.
 *
 * @author Daniel Sagenschneider
 */
public final class LoginTokens {

	private final String accessToken;

	private final String idToken;

	private final String refreshToken;

	private final int expiresInSeconds;

	/**
	 * Instantiate.
	 *
	 * @param accessToken      Access token.
	 * @param idToken          ID token.
	 * @param refreshToken     Refresh token. May be <code>null</code> when
	 *                         refreshing.
	 * @param expiresInSeconds Seconds until the access token expires.
	 */
	public LoginTokens(String accessToken, String idToken, String refreshToken, int expiresInSeconds) {
		this.accessToken = accessToken;
		this.idToken = idToken;
		this.refreshToken = refreshToken;
		this.expiresInSeconds = expiresInSeconds;
	}

	/**
	 * Obtains the access token, to send with each request.
	 *
	 * @return Access token.
	 */
	public String getAccessToken() {
		return this.accessToken;
	}

	/**
	 * Obtains the ID token, describing the user to the front end.
	 *
	 * @return ID token.
	 */
	public String getIdToken() {
		return this.idToken;
	}

	/**
	 * Obtains the refresh token, to get new tokens.
	 *
	 * @return Refresh token. May be <code>null</code> when refreshing.
	 */
	public String getRefreshToken() {
		return this.refreshToken;
	}

	/**
	 * Obtains the seconds until the access token expires.
	 *
	 * @return Seconds until the access token expires.
	 */
	public int getExpiresInSeconds() {
		return this.expiresInSeconds;
	}

	@Override
	public String toString() {
		return "LoginTokens[expiresIn=" + this.expiresInSeconds + "s, tokens=****]";
	}

}
