package net.officefloor.cloud.maven.example;

import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * An example application a guide shows, as the template's
 * <code>Application</code> is written.
 *
 * @author Daniel Sagenschneider
 */
public class StoreApplication implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		// START SNIPPET: store
		OfficeArchitect office = context.getOfficeArchitect();
		office.addOfficeManagedObjectSource("ORDERS", OrdersTableManagedObjectSource.class.getName())
				.addOfficeManagedObject("ORDERS", ManagedObjectScope.THREAD);
		// END SNIPPET: store
	}

}
