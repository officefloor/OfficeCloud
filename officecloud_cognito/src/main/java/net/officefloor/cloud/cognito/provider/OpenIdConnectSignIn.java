package net.officefloor.cloud.cognito.provider;

import java.util.Map;

import software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderTypeType;

/**
 * <p>
 * Sign in with any OpenID Connect provider, such as Microsoft, Okta or Auth0.
 * <p>
 * Cognito charges for users of OpenID Connect providers beyond 50 monthly
 * active users, so these are only added when chosen.
 * <p>
 * Use directly, or extend with a constructor taking no arguments so it can be
 * named by class in configuration, as the plug in for LinkedIn does.
 *
 * @author Daniel Sagenschneider
 */
public class OpenIdConnectSignIn extends SignInProvider {

	/**
	 * Detail for the issuer.
	 */
	public static final String OIDC_ISSUER = "oidc_issuer";

	/**
	 * Detail for how Cognito requests the user's attributes.
	 */
	public static final String ATTRIBUTES_REQUEST_METHOD = "attributes_request_method";

	/**
	 * Issuer.
	 */
	private final String issuer;

	/**
	 * Addresses of the provider's endpoints, when given rather than read from its
	 * discovery document.
	 */
	private Map<String, String> endpoints = Map.of();

	/**
	 * <p>
	 * Gives the provider's endpoint addresses, so Cognito need not read the
	 * issuer's discovery document, which it otherwise does on every change to the
	 * provider.
	 *
	 * @param authorizeUrl  Authorization endpoint.
	 * @param tokenUrl      Token endpoint.
	 * @param attributesUrl User information endpoint.
	 * @param jwksUri       Key set address.
	 * @return <code>this</code>.
	 */
	protected OpenIdConnectSignIn endpoints(String authorizeUrl, String tokenUrl, String attributesUrl,
			String jwksUri) {
		Map<String, String> addresses = new java.util.LinkedHashMap<>();
		addresses.put("authorize_url", authorizeUrl);
		addresses.put("token_url", tokenUrl);
		addresses.put("attributes_url", attributesUrl);
		addresses.put("jwks_uri", jwksUri);
		for (Map.Entry<String, String> address : addresses.entrySet()) {
			if ((address.getValue() == null) || !address.getValue().startsWith("https://")) {
				throw new IllegalArgumentException(address.getKey() + " must be an https address");
			}
		}
		this.endpoints = java.util.Collections.unmodifiableMap(addresses);
		return this;
	}

	/**
	 * Instantiate.
	 *
	 * @param id              Identifier, in lower case letters, digits and
	 *                        dashes, such as <code>okta</code>.
	 * @param name            Name of the provider in the user pool, such as
	 *                        <code>Okta</code>.
	 * @param issuer          Issuer, from which Cognito reads the provider's
	 *                        <code>/.well-known/openid-configuration</code>.
	 * @param authorizeScopes Scopes, separated by spaces. Must include
	 *                        <code>openid</code>.
	 */
	public OpenIdConnectSignIn(String id, String name, String issuer, String authorizeScopes) {
		super(id, name, IdentityProviderTypeType.OIDC, authorizeScopes);
		if ((issuer == null) || (!issuer.startsWith("https://"))) {
			throw new IllegalArgumentException("OpenID Connect issuer must be an https address: " + issuer);
		}
		if (!(" " + authorizeScopes + " ").contains(" openid ")) {
			throw new IllegalArgumentException("OpenID Connect scopes must include openid: " + authorizeScopes);
		}
		this.issuer = issuer;
	}

	/**
	 * Obtains the issuer.
	 *
	 * @return Issuer.
	 */
	public String getIssuer() {
		return this.issuer;
	}

	@Override
	public Map<String, String> getAttributeMapping() {
		return Map.of("email", "email", "name", "name", "given_name", "given_name", "family_name", "family_name");
	}

	@Override
	protected void loadDetails(Map<String, String> details) {
		details.put(OIDC_ISSUER, this.issuer);
		details.put(ATTRIBUTES_REQUEST_METHOD, "GET");
		details.putAll(this.endpoints);
	}

}
