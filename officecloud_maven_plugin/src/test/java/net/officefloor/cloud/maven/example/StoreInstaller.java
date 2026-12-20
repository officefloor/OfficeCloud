package net.officefloor.cloud.maven.example;

import java.util.List;

import net.officefloor.cloud.cloudformation.ComponentInstaller;
import net.officefloor.cloud.cloudformation.ComponentNeed;

/**
 * Installer of the example component, saying what it needs.
 *
 * @author Daniel Sagenschneider
 */
public class StoreInstaller implements ComponentInstaller {

	@Override
	public List<ComponentNeed> getNeeds() {
		return List.of(ComponentNeed.setting("table", "Name of the orders table", "store.table", "[a-z_]+"),
				ComponentNeed.secret("api-key", "Key of the orders service, from its console", "store.api_key"));
	}

}
