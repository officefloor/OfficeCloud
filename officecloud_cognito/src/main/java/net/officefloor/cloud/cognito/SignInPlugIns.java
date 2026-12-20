package net.officefloor.cloud.cognito;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;

import net.officefloor.cloud.cognito.provider.SignInProvider;

/**
 * Finds the {@link SignInPlugIn} instances on the class path.
 *
 * @author Daniel Sagenschneider
 */
public final class SignInPlugIns {

	/**
	 * Override of the {@link SignInPlugIn} instances, for testing.
	 */
	private static final ThreadLocal<List<SignInPlugIn>> override = new ThreadLocal<>();

	/**
	 * <p>
	 * Overrides the {@link SignInPlugIn} instances found on the class path, for
	 * the current thread.
	 * <p>
	 * This is for testing, where a test chooses the plug ins it tries. A plug in
	 * on the class path is otherwise always used, so is never on the class path of
	 * a test just to be tried.
	 *
	 * @param plugIns {@link SignInPlugIn} instances. <code>null</code> to clear
	 *                the override.
	 */
	public static void setOverride(List<SignInPlugIn> plugIns) {
		if (plugIns != null) {
			override.set(List.copyOf(plugIns));
		} else {
			override.remove();
		}
	}

	/**
	 * Loads the {@link SignInPlugIn} instances on the class path, or the override
	 * for the current thread, ordered by identifier.
	 *
	 * @param classLoader {@link ClassLoader} to find them with.
	 * @return {@link SignInPlugIn} instances.
	 * @throws IllegalArgumentException If two share an identifier, or one can not
	 *                                  be made.
	 */
	public static List<SignInPlugIn> load(ClassLoader classLoader) throws IllegalArgumentException {
		List<SignInPlugIn> overridden = override.get();
		Iterable<SignInPlugIn> candidates;
		try {
			candidates = (overridden != null) ? overridden
					: ServiceLoader.load(SignInPlugIn.class, classLoader).stream().map(ServiceLoader.Provider::get)
							.toList();
		} catch (ServiceConfigurationError ex) {
			throw new IllegalArgumentException("A sign in plug in could not be made: " + ex.getMessage(), ex);
		}

		// Each only once, in a fixed order
		Map<String, SignInPlugIn> found = new LinkedHashMap<>();
		for (SignInPlugIn plugIn : candidates) {
			String id = plugIn.getId();
			SignInPlugIn existing = found.putIfAbsent(id, plugIn);
			if ((existing != null) && (existing.getClass() != plugIn.getClass())) {
				throw new IllegalArgumentException("Sign in plug ins " + existing.getClass().getName() + " and "
						+ plugIn.getClass().getName() + " both have the identifier '" + id + "'");
			}
		}
		List<SignInPlugIn> plugIns = new ArrayList<>(found.values());
		plugIns.sort(Comparator.comparing(SignInPlugIn::getId));
		return plugIns;
	}

	/**
	 * Makes a plug in by its class name, as the deployer does once the stack
	 * exists.
	 *
	 * @param className Class name of a {@link SignInPlugIn} with a public
	 *                  constructor taking no arguments.
	 * @return {@link SignInPlugIn}.
	 * @throws IllegalArgumentException If not a plug in.
	 */
	public static SignInPlugIn of(String className) throws IllegalArgumentException {
		ClassLoader context = Thread.currentThread().getContextClassLoader();
		try {
			Class<?> clazz = Class.forName(className, true,
					(context != null) ? context : SignInPlugIns.class.getClassLoader());
			if (!SignInPlugIn.class.isAssignableFrom(clazz)) {
				throw new IllegalArgumentException("'" + className + "' is not a " + SignInPlugIn.class.getName());
			}
			return (SignInPlugIn) clazz.getConstructor().newInstance();
		} catch (ClassNotFoundException ex) {
			throw new IllegalArgumentException("Unknown sign in plug in '" + className + "'");
		} catch (ReflectiveOperationException ex) {
			throw new IllegalArgumentException(
					"Sign in plug in '" + className + "' needs a public constructor with no arguments", ex);
		}
	}

	/**
	 * Obtains the {@link SignInProvider} instances of the plug ins.
	 *
	 * @param plugIns {@link SignInPlugIn} instances.
	 * @return {@link SignInProvider} instances.
	 */
	public static List<SignInProvider> providers(List<SignInPlugIn> plugIns) {
		return plugIns.stream().map(SignInPlugIn::getSignInProvider).flatMap(Optional::stream).toList();
	}

	/**
	 * All access via static methods.
	 */
	private SignInPlugIns() {
	}

}
