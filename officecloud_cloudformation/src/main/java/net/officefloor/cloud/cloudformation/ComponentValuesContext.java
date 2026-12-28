package net.officefloor.cloud.cloudformation;

import java.util.Optional;

/**
 * Context for a {@link ComponentInstaller} to work out its
 * {@link ComponentValue} instances from the application.
 *
 * @author Daniel Sagenschneider
 */
public interface ComponentValuesContext {

	/**
	 * Obtains a setting, including each a {@link ComponentNeed} collected.
	 *
	 * @param name Qualified name, such as <code>cognito.domain</code>.
	 * @return Value, if set.
	 */
	Optional<String> getProperty(String name);

	/**
	 * Obtains the AWS region the application deploys to, such as
	 * <code>us-east-1</code>.
	 *
	 * @return AWS region.
	 */
	String getRegion();

	/**
	 * Obtains the application's address, such as
	 * <code>https://shop.example.com</code>, with no path.
	 *
	 * @return Application's address, or empty if not yet deployed.
	 */
	Optional<String> getApplicationAddress();

}
