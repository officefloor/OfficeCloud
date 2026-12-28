package net.officefloor.cloud.cognito;

import java.util.Optional;
import java.util.function.Function;

import net.officefloor.cloud.cognito.provider.SignInProvider;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolClientRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolRequest;

/**
 * <p>
 * A way of signing in, plugged in to the user pool by being on the class
 * path.
 * <p>
 * The base, <code>officecloud_cognito</code>, knows no way of signing in. Each
 * is a plug in, such as a user name and password, or Google, listed in
 * <code>META-INF/services/net.officefloor.cloud.cognito.SignInPlugIn</code> of
 * its jar. Adding its dependency to the application is all it takes: the base
 * finds it with {@link java.util.ServiceLoader}, and sets the user pool up for
 * it.
 * <p>
 * The user pool and its app client are described once, from the same requests
 * for CloudFormation as for AWS Emulator, and each plug in adds its part to
 * them, then its endpoints beside the base's.
 * <p>
 * A plug in needs a public constructor taking no arguments.
 *
 * @author Daniel Sagenschneider
 */
public interface SignInPlugIn {

	/**
	 * Obtains the identifier, in lower case letters, digits and dashes, such as
	 * <code>google</code>. Two plug ins on the class path may not share one.
	 *
	 * @return Identifier.
	 */
	String getId();

	/**
	 * Obtains the file of the plug in's own settings, such as the password's
	 * <code>mfa.issuer</code>, as {@link net.officefloor.cloud.cloudformation.ComponentSettings}
	 * says, so an installer keeps them in a file of their own. Each is given to
	 * {@link #userPool(CreateUserPoolRequest.Builder, Function)} and by
	 * {@link CognitoLogin#getSetting(String)}, where what Java gives wins.
	 *
	 * @return File of its settings, such as
	 *         <code>officeauthentication/password.properties</code>, or empty if
	 *         it has none.
	 */
	default Optional<String> getSettingsFile() {
		return Optional.empty();
	}

	/**
	 * Obtains the third party Cognito signs users in through for this plug in,
	 * such as Google.
	 *
	 * @return {@link SignInProvider}, or empty if the plug in signs in another
	 *         way.
	 */
	default Optional<SignInProvider> getSignInProvider() {
		return Optional.empty();
	}

	/**
	 * Indicates whether an administrator of the live application may be made
	 * with a user name and password typed on OfficeAssistant's page, as the
	 * password's plug in allows. An administrator signing in through a
	 * {@link SignInProvider} is made from their sign in, so needs nothing here.
	 *
	 * @return <code>true</code> if made with a user name and password.
	 */
	default boolean isAdministratorByPassword() {
		return false;
	}

	/**
	 * Adds the plug in's settings to the user pool, such as its password policy.
	 * The settings fixed once a pool exists are the base's, so adding a plug in
	 * later never needs another pool.
	 *
	 * @param request  {@link CreateUserPoolRequest.Builder}.
	 * @param settings Settings of sign in, by property name, or <code>null</code>
	 *                 when not set.
	 */
	default void userPool(CreateUserPoolRequest.Builder request, Function<String, String> settings) {
		// None by default
	}

	/**
	 * Adds the plug in's settings to the app client, such as the flows it signs
	 * in with.
	 *
	 * @param request {@link CreateUserPoolClientRequest.Builder}.
	 */
	default void appClient(CreateUserPoolClientRequest.Builder request) {
		// None by default
	}

	/**
	 * Sets up what CloudFormation can not, once the user pool exists, such as
	 * authenticator app MFA.
	 *
	 * @param cognito    {@link CognitoIdentityProviderClient}.
	 * @param userPoolId Identifier of the user pool.
	 */
	default void afterUserPool(CognitoIdentityProviderClient cognito, String userPoolId) {
		// None by default
	}

	/**
	 * Adds the plug in's endpoints, beside the base's under the same path.
	 *
	 * @param endpoints {@link SignInEndpoints}.
	 */
	default void endpoints(SignInEndpoints endpoints) {
		// None by default
	}

}
