package net.officefloor.cloud.dynamodb.example;

// START SNIPPET: application
import net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, keeping its data.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		// START SNIPPET: store
		OfficeArchitect office = context.getOfficeArchitect();

		// Keeps all the application's data, in one table
		OfficeManagedObjectSource store = office.addOfficeManagedObjectSource("STORE",
				KeyValueStoreManagedObjectSource.class.getName());
		store.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_TABLE, "data");
		store.addOfficeManagedObject("STORE", ManagedObjectScope.THREAD);
		// END SNIPPET: store
	}

}
// END SNIPPET: application
