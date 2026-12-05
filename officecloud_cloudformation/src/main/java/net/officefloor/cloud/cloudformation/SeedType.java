package net.officefloor.cloud.cloudformation;

import java.nio.file.Path;
import java.util.Map;

/**
 * <p>
 * Loads one type of {@link Seed}: the data a part starts with when the
 * application runs locally, such as the items of a key value store.
 * <p>
 * The seed is saved as data, its type and settings, so a tool running the
 * application from its files can load it. The module owning the type provides
 * this, found through {@link java.util.ServiceLoader}, so it is listed in
 * <code>META-INF/services/net.officefloor.cloud.cloudformation.SeedType</code>.
 * <p>
 * It loads into a part just deployed, so it never needs to remove what was
 * there before.
 *
 * @author Daniel Sagenschneider
 */
public interface SeedType {

	/**
	 * Obtains the type of seed this loads, such as <code>store</code>.
	 *
	 * @return Type.
	 */
	String getType();

	/**
	 * Loads the seed data.
	 *
	 * @param settings Settings of the seed, as described.
	 * @param seed     The application's seed folder. A part holding no seed
	 *                 data in it loads nothing.
	 * @param context  {@link AfterDeploymentContext} of what was deployed.
	 * @throws Exception If fails, such as the seed data not being in its
	 *                   format.
	 */
	void load(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception;

}
