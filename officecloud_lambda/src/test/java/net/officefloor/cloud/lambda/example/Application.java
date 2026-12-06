package net.officefloor.cloud.lambda.example;

// START SNIPPET: application
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, run on AWS Lambda behind CloudFront.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		// Each part from OfficeCloud is added here, when the application needs it
	}

}
// END SNIPPET: application
