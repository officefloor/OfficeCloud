package net.officefloor.cloud.email.example;

// START SNIPPET: application
import net.officefloor.cloud.ses.EmailSenderManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, sending email.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		// START SNIPPET: email
		OfficeArchitect office = context.getOfficeArchitect();

		// Sends email from the person's own address, at their domain
		OfficeManagedObjectSource email = office.addOfficeManagedObjectSource("EMAIL",
				EmailSenderManagedObjectSource.class.getName());
		email.addProperty(EmailSenderManagedObjectSource.PROPERTY_FROM, "orders@example.com");
		email.addOfficeManagedObject("EMAIL", ManagedObjectScope.THREAD);
		// END SNIPPET: email
	}

}
// END SNIPPET: application
