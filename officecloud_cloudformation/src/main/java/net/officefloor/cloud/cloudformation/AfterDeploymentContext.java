package net.officefloor.cloud.cloudformation;

import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;

/**
 * What {@link AfterDeployment} work can use.
 *
 * @author Daniel Sagenschneider
 */
public interface AfterDeploymentContext {

	/**
	 * Obtains a setting the stack produced, such as a user pool id.
	 *
	 * @param name Name of the setting.
	 * @return Value.
	 */
	String getSetting(String name);

	/**
	 * Configures an AWS SDK client builder for where the stack was deployed.
	 *
	 * @param <B>     Builder type.
	 * @param <C>     Client type.
	 * @param builder Builder.
	 * @return The same builder.
	 */
	<B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder);

	/**
	 * Obtains the endpoint all AWS services are reached at, such as AWS
	 * Emulator.
	 *
	 * @return Endpoint, or empty for AWS as normal.
	 */
	java.util.Optional<java.net.URI> getEndpoint();

	/**
	 * Reads a secret.
	 *
	 * @param name Name, under the secrets path.
	 * @return Value.
	 */
	String readSecret(String name);

	/**
	 * Writes a secret, replacing any earlier value.
	 *
	 * @param name  Name, under the secrets path.
	 * @param value Value.
	 */
	void writeSecret(String name, String value);

	/**
	 * Obtains the person's answer to an {@link AfterDeploymentAsk}. Held in
	 * memory only, never saved.
	 *
	 * @param name Name of the {@link AfterDeploymentAsk}.
	 * @return Answer, or empty if not answered.
	 */
	default java.util.Optional<String> getAnswer(String name) {
		return java.util.Optional.empty();
	}

	/**
	 * Tells the person what the work did, in plain words. Never give a secret.
	 *
	 * @param message Message.
	 */
	default void progress(String message) {
	}

}
