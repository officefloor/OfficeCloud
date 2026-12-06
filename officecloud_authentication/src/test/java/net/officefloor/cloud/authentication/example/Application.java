package net.officefloor.cloud.authentication.example;

// START SNIPPET: application
import net.officefloor.cloud.authentication.CognitoHttpSecurity;
import net.officefloor.cloud.authentication.CognitoLoginManagedObjectSource;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, with sign in.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		// START SNIPPET: signin
		OfficeArchitect office = context.getOfficeArchitect();

		// Keeps the secrets sign in needs, such as its app client's
		office.addOfficeManagedObjectSource("SECRETS", SecretsManagedObjectSource.class.getName())
				.addOfficeManagedObject("SECRETS", ManagedObjectScope.THREAD);

		// Signs people in, with a session held on the server
		CognitoHttpSecurity.addCognitoSecurity("SIGN_IN", context.getHttpSecurityArchitect(), office, (signIn) -> {
			signIn.addProperty(CognitoLoginManagedObjectSource.PROPERTY_MFA_ISSUER, "My Application");
		});

		// The sign in endpoints, under /api/auth
		CognitoHttpSecurity.addLoginEndpoints("/api/auth", context.getWebArchitect(), office);
		// END SNIPPET: signin
	}

}
// END SNIPPET: application
