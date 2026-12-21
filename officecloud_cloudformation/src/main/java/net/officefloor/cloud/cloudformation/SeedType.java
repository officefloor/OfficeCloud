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

	/**
	 * <p>
	 * Saves the data the part holds now, deployed, into a seed folder, in the
	 * same format {@link #load(Map, Path, AfterDeploymentContext)} reads. So a
	 * save is a seed of what is live.
	 * <p>
	 * Never saves a secret or a password, an identifier AWS makes, or what
	 * lapses by itself. A part holding no data writes nothing.
	 *
	 * @param settings Settings of the seed, as described.
	 * @param saved    Seed folder to save into.
	 * @param context  {@link AfterDeploymentContext} of what is deployed.
	 * @throws Exception If fails.
	 */
	void save(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception;

	/**
	 * Restores what {@link #save(Map, Path, AfterDeploymentContext)} saved
	 * into the part just deployed, wherever it is deployed. What was never
	 * saved, such as a password, is taken from the answers of the context, or
	 * left for the person to set again.
	 *
	 * @param settings Settings of the seed, as described.
	 * @param saved    Seed folder saved into.
	 * @param context  {@link AfterDeploymentContext} of what was deployed.
	 * @throws Exception If fails.
	 */
	void restore(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception;

}
