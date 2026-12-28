package net.officefloor.cloud.cognito.provider;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cognito.SignInPlugIn;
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
 * A provider is a {@link SignInPlugIn}, used when on the class path, listed
 * in its jar's
 * <code>META-INF/services/net.officefloor.cloud.cognito.SignInPlugIn</code>.
 * Any OpenID Connect provider extends {@link OpenIdConnectSignIn}.
 *
 * @author Daniel Sagenschneider
 */
public abstract class SignInProvider implements SignInPlugIn {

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
	 * Detail holding a private key in PEM form, issued in place of an app
	 * secret, as Apple does. Tests make up a real key for it.
	 */
	public static final String PRIVATE_KEY = "private_key";

	/**
	 * Makes a provider by its class name, as the deployer does once the stack
	 * exists.
	 *
	 * @param className Class name of a {@link SignInProvider} with a public
	 *                  constructor taking no arguments.
	 * @return {@link SignInProvider}.
	 * @throws IllegalArgumentException If not a provider.
	 */
	public static SignInProvider of(String className) throws IllegalArgumentException {
		SignInPlugIn plugIn = net.officefloor.cloud.cognito.SignInPlugIns.of(className);
		if (!(plugIn instanceof SignInProvider provider)) {
			throw new IllegalArgumentException("'" + className + "' is not a " + SignInProvider.class.getName());
		}
		return provider;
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
	@Override
	public String getId() {
		return this.id;
	}

	@Override
	public Optional<SignInProvider> getSignInProvider() {
		return Optional.of(this);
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
	 * Obtains the name people know the provider by, such as <code>Apple</code>,
	 * for a button saying Sign in with Apple. By default the name in the user
	 * pool.
	 *
	 * @return Name people know the provider by.
	 */
	public String getLabel() {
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
	 * Obtains how a made up value of a detail is made for running locally, where
	 * the sign in page of this computer stands in for the provider, so nothing
	 * real is needed until released. By default an elliptic curve private key for
	 * {@link #PRIVATE_KEY}, and random text for any other.
	 *
	 * @param detail Detail, one of {@link #getSecretDetails()}.
	 * @return {@link CloudFormationTemplate.LocalSecret}.
	 */
	public CloudFormationTemplate.LocalSecret getLocalSecret(String detail) {
		return PRIVATE_KEY.equals(detail) ? CloudFormationTemplate.LocalSecret.EC_PRIVATE_KEY
				: CloudFormationTemplate.LocalSecret.TEXT;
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
	 * By default the email and full name. A provider adds what more it gives, such
	 * as the first and last name. One it does not send at a sign in is left as it
	 * was, so none stops a person signing in.
	 * <p>
	 * Whether the provider confirmed the email is not mapped, as a confirmed email
	 * may be signed in with in place of the user name, so could take over that of
	 * another user with the same email.
	 *
	 * @return Map of user pool attribute to provider attribute.
	 */
	public Map<String, String> getAttributeMapping() {
		return Map.of("email", "email", "name", "name");
	}

	/*
	 * ======================= Object ===========================
	 */

	@Override
	public String toString() {
		return "SignInProvider[" + this.id + "]";
	}

}
