package net.officefloor.cloud.cloudformation;

import java.util.Optional;

/**
 * Context for a {@link ComponentInstaller} to change the application's
 * settings. Each is named qualified by the component reading it, such as
 * <code>cognito.domain</code>, and kept in that component's own file, as
 * {@link ComponentSettings} says.
 *
 * @author Daniel Sagenschneider
 */
public interface ComponentInstallContext {

	/**
	 * Obtains the name of the component, as in the catalogue.
	 *
	 * @return Name of the component.
	 */
	String getComponentName();

	/**
	 * Obtains a setting.
	 *
	 * @param name Qualified name, such as <code>cognito.domain</code>.
	 * @return Value, if set.
	 */
	Optional<String> getProperty(String name);

	/**
	 * Sets a setting, replacing any value it had.
	 *
	 * @param name  Qualified name, such as <code>cognito.domain</code>.
	 * @param value Value.
	 */
	void setProperty(String name, String value);

	/**
	 * Removes a setting. Nothing changes if it is not set.
	 *
	 * @param name Qualified name, such as <code>cognito.domain</code>.
	 */
	void removeProperty(String name);

}
