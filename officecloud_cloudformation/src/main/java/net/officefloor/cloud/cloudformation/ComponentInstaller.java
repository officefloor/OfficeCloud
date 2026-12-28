package net.officefloor.cloud.cloudformation;

import java.util.List;

/**
 * <p>
 * Adds a component to an application, and removes it again, so the component's
 * own code does what the AI would otherwise write.
 * <p>
 * A component's back end works by being on the class path, so the installer
 * changes only the application's configuration, never its Java. The
 * component's description names its installer, a class in its jar with a
 * public constructor taking nothing.
 * <p>
 * It runs only as the component is added or removed, in a Maven goal of the
 * application's own build. Reading the catalogue never runs it, so what it
 * needs is written into the component's description as the component builds.
 *
 * @author Daniel Sagenschneider
 */
public interface ComponentInstaller {

	/**
	 * Obtains what must be collected before the component works, such as a
	 * secret the person types.
	 *
	 * @return {@link ComponentNeed} instances, in the order to ask for them.
	 */
	default List<ComponentNeed> getNeeds() {
		return List.of();
	}

	/**
	 * Adds the component's configuration to the application. The component's
	 * dependency is already added. Running it again changes nothing more.
	 *
	 * @param context {@link ComponentInstallContext}.
	 * @throws Exception If fails to add.
	 */
	default void install(ComponentInstallContext context) throws Exception {
	}

	/**
	 * Removes what {@link #install(ComponentInstallContext)} added, so removing
	 * is the same change undone. The component's dependency is removed after.
	 *
	 * @param context {@link ComponentInstallContext}.
	 * @throws Exception If fails to remove.
	 */
	default void remove(ComponentInstallContext context) throws Exception {
	}

	/**
	 * Obtains values for elsewhere, such as the callback address a provider's
	 * console needs, worked out from the application, so the AI never guesses
	 * one.
	 *
	 * @param context {@link ComponentValuesContext}.
	 * @return {@link ComponentValue} instances.
	 * @throws Exception If fails to work out the values.
	 */
	default List<ComponentValue> getValues(ComponentValuesContext context) throws Exception {
		return List.of();
	}

}
