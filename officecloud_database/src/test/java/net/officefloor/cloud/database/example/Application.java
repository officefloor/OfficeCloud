package net.officefloor.cloud.database.example;

// START SNIPPET: application
import net.officefloor.cloud.database.DatabaseDataSourceManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.jpa.JpaManagedObjectSource;
import net.officefloor.jpa.JpaManagedObjectSource.DependencyType;
import net.officefloor.jpa.hibernate.HibernateJpaManagedObjectSource;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, keeping its data in the database.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		// START SNIPPET: database
		OfficeArchitect office = context.getOfficeArchitect();

		// The database, a DSQL cluster of the application's own
		OfficeManagedObjectSource dataSource = office.addOfficeManagedObjectSource("DATA_SOURCE",
				DatabaseDataSourceManagedObjectSource.class.getName());
		dataSource.addOfficeManagedObject("DATA_SOURCE", ManagedObjectScope.THREAD);

		// JPA on the database, giving steps an EntityManager
		OfficeManagedObjectSource jpa = office.addOfficeManagedObjectSource("JPA",
				HibernateJpaManagedObjectSource.class.getName());
		jpa.addProperty(JpaManagedObjectSource.PROPERTY_PERSISTENCE_UNIT, "app");
		jpa.addProperty(JpaManagedObjectSource.PROPERTY_DEPENDENCY_TYPE, DependencyType.datasource.name());
		jpa.addOfficeManagedObject("JPA", ManagedObjectScope.THREAD);
		// END SNIPPET: database
	}

}
// END SNIPPET: application
