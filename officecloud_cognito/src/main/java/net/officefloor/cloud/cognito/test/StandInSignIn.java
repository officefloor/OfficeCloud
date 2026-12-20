package net.officefloor.cloud.cognito.test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import net.officefloor.cloud.cognito.CognitoUserPoolSettings;
import net.officefloor.cloud.cognito.SignInPlugIn;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolClientRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExplicitAuthFlowsType;

/**
 * <p>
 * Lets the test users sign in with their password, whatever plug ins the test
 * has, so {@link LocalHostedLogin}, standing in for Cognito's hosted sign in,
 * obtains the chosen test user's tokens. Added by {@link CognitoExtension}
 * always.
 * <p>
 * Each test user has a password of at least
 * {@link CognitoUserPoolSettings#MINIMUM_PASSWORD_LENGTH} characters, as the
 * seed users do. So when no plug in sets the user pool's password policy, it
 * sets one accepting them.
 *
 * @author Daniel Sagenschneider
 */
public class StandInSignIn implements SignInPlugIn {

	/**
	 * Identifier.
	 */
	public static final String ID = "stand-in";

	@Override
	public String getId() {
		return ID;
	}

	@Override
	public void userPool(CreateUserPoolRequest.Builder request, Function<String, String> settings) {
		if (request.build().policies() == null) {
			request.policies((policies) -> policies.passwordPolicy((password) -> password
					.minimumLength(CognitoUserPoolSettings.MINIMUM_PASSWORD_LENGTH).requireLowercase(false)
					.requireUppercase(false).requireNumbers(false).requireSymbols(false)));
		}
	}

	@Override
	public void appClient(CreateUserPoolClientRequest.Builder request) {
		List<ExplicitAuthFlowsType> flows = new ArrayList<>(request.build().explicitAuthFlows());
		if (!flows.contains(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH)) {
			flows.add(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH);
		}
		request.explicitAuthFlows(flows);
	}

}
