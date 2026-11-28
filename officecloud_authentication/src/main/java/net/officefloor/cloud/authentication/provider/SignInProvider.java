package net.officefloor.cloud.authentication.provider;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import net.officefloor.cloud.secrets.Secrets;
import software.amazon.awssdk.services.cognitoidentityprovider.model.IdentityProviderTypeType;

/**
 * <p>
 * A third party that Cognito signs users in through, such as Google.
 * <p>
 * Cognito speaks to the provider, so the sign in flow is the same for every
 * provider. A provider only describes how the user pool is set up for it: its
 * Cognito name and type, the scopes it asks for, and the details Cognito needs,
 * such as the app id and secret the provider issued. Those details are read
 * from {@link Secrets}, named <code>cognito.provider.&lt;id&gt;.&lt;detail&gt;</code>.
 * <p>
 * Ready made providers are {@link GoogleSignIn}, {@link FacebookSignIn},
 * {@link AppleSignIn}, {@link AmazonSignIn} and {@link LinkedInSignIn}. Any
 * other OpenID Connect provider is added with {@link OpenIdConnectSignIn},
 * either directly or by extending it.
 *
 * @author Daniel Sagenschneider
 */
public abstract class SignInProvider {

	/**
	 * Prefix of the names of the secrets holding a provider's details.
	 */
	public static final String SECRET_PREFIX = "cognito.provider.";

	/**
	 * Detail for the app id the provider issued.
	 */
	public static final String CLIENT_ID = "client_id";

	/**
	 * Detail for the app secret the provider issued.
	 */
	public static final String CLIENT_SECRET = "client_secret";

	/**
	 * Detail for the scopes asked of the provider.
	 */
	public static final String AUTHORIZE_SCOPES = "authorize_scopes";

	/**
	 * Ready made providers, by identifier.
	 */
	private static final Map<String, Supplier<SignInProvider>> READY_MADE = Map.of(GoogleSignIn.ID,
			GoogleSignIn::new, FacebookSignIn.ID, FacebookSignIn::new, AppleSignIn.ID, AppleSignIn::new,
			AmazonSignIn.ID, AmazonSignIn::new, LinkedInSignIn.ID, LinkedInSignIn::new);

	/**
	 * <p>
	 * Obtains the providers from a list separated by commas.
	 * <p>
	 * Each entry is the identifier of a ready made provider, such as
	 * <code>google</code>, or the class name of a {@link SignInProvider} with a
	 * public constructor taking no arguments.
	 *
	 * @param providers Providers separated by commas. May be <code>null</code>.
	 * @return The {@link SignInProvider} instances.
	 * @throws IllegalArgumentException If an entry is not a provider, or two have
	 *                                  the same identifier.
	 */
	public static List<SignInProvider> parse(String providers) throws IllegalArgumentException {
		List<SignInProvider> list = new ArrayList<>();
		if ((providers == null) || providers.isBlank()) {
			return list;
		}
		for (String entry : providers.split(",")) {
			String value = entry.trim();
			if (value.isEmpty()) {
				continue;
			}
			SignInProvider provider = of(value);
			for (SignInProvider existing : list) {
				if (existing.getId().equals(provider.getId())) {
					throw new IllegalArgumentException("Sign in provider '" + provider.getId() + "' is listed twice");
				}
			}
			list.add(provider);
		}
		return list;
	}

	/**
	 * Obtains a provider by its identifier or class name.
	 *
	 * @param provider Identifier of a ready made provider, or the class name of a
	 *                 {@link SignInProvider}.
	 * @return {@link SignInProvider}.
	 * @throws IllegalArgumentException If not a provider.
	 */
	public static SignInProvider of(String provider) throws IllegalArgumentException {
		Supplier<SignInProvider> readyMade = READY_MADE.get(provider.toLowerCase(Locale.ROOT));
		if (readyMade != null) {
			return readyMade.get();
		}
		try {
			Class<?> clazz = Class.forName(provider, true, SignInProvider.class.getClassLoader());
			if (!SignInProvider.class.isAssignableFrom(clazz)) {
				throw new IllegalArgumentException("'" + provider + "' is not a " + SignInProvider.class.getName());
			}
			return (SignInProvider) clazz.getConstructor().newInstance();
		} catch (ClassNotFoundException ex) {
			throw new IllegalArgumentException("Unknown sign in provider '" + provider + "'. Use one of "
					+ String.join(", ", READY_MADE.keySet().stream().sorted().toList()) + ", or a class name");
		} catch (ReflectiveOperationException ex) {
			throw new IllegalArgumentException(
					"Sign in provider '" + provider + "' needs a public constructor with no arguments", ex);
		}
	}

	/**
	 * Identifier, used in the sign in path and secret names.
	 */
	private final String id;

	/**
	 * Name of the provider in the user pool.
	 */
	private final String name;

	/**
	 * Type of provider.
	 */
	private final IdentityProviderTypeType type;

	/**
	 * Scopes asked of the provider.
	 */
	private final String authorizeScopes;

	/**
	 * Instantiate.
	 *
	 * @param id              Identifier, in lower case letters, digits and
	 *                        dashes, such as <code>google</code>. Used in the
	 *                        sign in path and the secret names.
	 * @param name            Name of the provider in the user pool, such as
	 *                        <code>Google</code>.
	 * @param type            Type of provider.
	 * @param authorizeScopes Scopes asked of the provider, written as the provider
	 *                        expects them.
	 */
	protected SignInProvider(String id, String name, IdentityProviderTypeType type, String authorizeScopes) {
		if ((id == null) || (!id.matches("[a-z0-9][a-z0-9-]*"))) {
			throw new IllegalArgumentException(
					"Sign in provider identifier must be lower case letters, digits and dashes: " + id);
		}
		this.id = id;
		this.name = name;
		this.type = type;
		this.authorizeScopes = authorizeScopes;
	}

	/**
	 * Obtains the identifier, such as <code>google</code>, used in the sign in
	 * path <code>&lt;base&gt;/login/&lt;id&gt;</code>.
	 *
	 * @return Identifier.
	 */
	public String getId() {
		return this.id;
	}

	/**
	 * Obtains the name of the provider in the user pool, such as
	 * <code>Google</code>. Sent to Cognito to choose the provider.
	 *
	 * @return Name of the provider in the user pool.
	 */
	public String getName() {
		return this.name;
	}

	/**
	 * Obtains the type of provider.
	 *
	 * @return Type of provider.
	 */
	public IdentityProviderTypeType getProviderType() {
		return this.type;
	}

	/**
	 * Obtains the scopes asked of the provider.
	 *
	 * @return Scopes asked of the provider.
	 */
	public String getAuthorizeScopes() {
		return this.authorizeScopes;
	}

	/**
	 * <p>
	 * Indicates whether users of this provider are charged by Cognito beyond a
	 * small allowance.
	 * <p>
	 * Users of Google, Facebook, Apple and Amazon count in the 10,000 free
	 * monthly active users. Users of OpenID Connect and SAML providers have only
	 * 50 free monthly active users, then each is charged.
	 *
	 * @return <code>true</code> if charged beyond 50 users a month.
	 */
	public boolean isChargedPerUser() {
		return (this.type == IdentityProviderTypeType.OIDC) || (this.type == IdentityProviderTypeType.SAML);
	}

	/**
	 * Obtains the name of the secret holding a detail.
	 *
	 * @param detail Detail, such as {@link #CLIENT_SECRET}.
	 * @return Name of the secret.
	 */
	public String getSecretName(String detail) {
		return SECRET_PREFIX + this.id + "." + detail;
	}

	/**
	 * Obtains the details read from {@link Secrets}. By default the app id and
	 * secret the provider issued.
	 *
	 * @return Details read from {@link Secrets}.
	 */
	public List<String> getSecretDetails() {
		return List.of(CLIENT_ID, CLIENT_SECRET);
	}

	/**
	 * Loads the details that are not secret, beyond the scopes. None by default.
	 *
	 * @param details Details to load.
	 */
	protected void loadDetails(Map<String, String> details) {
		// None by default
	}

	/**
	 * Obtains the details Cognito needs to set up the provider.
	 *
	 * @param secrets {@link Secrets}.
	 * @return Details. These include secrets, so must never be logged.
	 */
	public Map<String, String> getProviderDetails(Secrets secrets) {
		Map<String, String> details = new LinkedHashMap<>();
		details.put(AUTHORIZE_SCOPES, this.authorizeScopes);
		this.loadDetails(details);
		for (String detail : this.getSecretDetails()) {
			details.put(detail, secrets.getSecret(this.getSecretName(detail)).reveal());
		}
		return Collections.unmodifiableMap(details);
	}

	/**
	 * Obtains how the provider's attributes map to the user pool's attributes.
	 * By default the email.
	 *
	 * @return Map of user pool attribute to provider attribute.
	 */
	public Map<String, String> getAttributeMapping() {
		return Map.of("email", "email");
	}

	/*
	 * ======================= Object ===========================
	 */

	@Override
	public String toString() {
		return "SignInProvider[" + this.id + "]";
	}

}
