package net.officefloor.cloud.storage.example;

// START SNIPPET: application
import net.officefloor.cloud.s3.FileStoreManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, keeping files.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		// START SNIPPET: files
		OfficeArchitect office = context.getOfficeArchitect();

		// Keeps files, in a private bucket
		office.addOfficeManagedObjectSource("FILES", FileStoreManagedObjectSource.class.getName())
				.addOfficeManagedObject("FILES", ManagedObjectScope.THREAD);
		// END SNIPPET: files
	}

}
// END SNIPPET: application
