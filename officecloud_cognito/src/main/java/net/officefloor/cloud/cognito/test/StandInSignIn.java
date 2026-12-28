package net.officefloor.cloud.cognito.test;

import java.util.ArrayList;
import java.util.List;

import net.officefloor.cloud.cognito.SignInPlugIn;
import software.amazon.awssdk.services.cognitoidentityprovider.model.CreateUserPoolClientRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExplicitAuthFlowsType;

/**
 * <p>
 * Lets the test users sign in with their password, whatever plug ins the test
 * has, so {@link LocalHostedLogin}, standing in for Cognito's hosted sign in,
 * obtains the chosen test user's tokens. Added by {@link CognitoExtension}
 * always. Each test user's password is accepted, as every user pool takes
 * one of only its length.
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
	public void appClient(CreateUserPoolClientRequest.Builder request) {
		List<ExplicitAuthFlowsType> flows = new ArrayList<>(request.build().explicitAuthFlows());
		if (!flows.contains(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH)) {
			flows.add(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH);
		}
		request.explicitAuthFlows(flows);
	}

}
