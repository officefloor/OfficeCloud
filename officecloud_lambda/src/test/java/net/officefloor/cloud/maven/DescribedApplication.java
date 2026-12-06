package net.officefloor.cloud.maven;

import net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.compile.impl.ApplicationOfficeFloorSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.spi.office.extension.OfficeExtensionContext;
import net.officefloor.compile.spi.office.extension.OfficeExtensionService;
import net.officefloor.compile.spi.office.extension.OfficeExtensionServiceFactory;
import net.officefloor.compile.spi.officefloor.DeployedOffice;
import net.officefloor.compile.spi.officefloor.OfficeFloorDeployer;
import net.officefloor.compile.spi.officefloor.extension.OfficeFloorExtensionContext;
import net.officefloor.compile.spi.officefloor.extension.OfficeFloorExtensionService;
import net.officefloor.compile.spi.officefloor.extension.OfficeFloorExtensionServiceFactory;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.ClassSectionSource;
import net.officefloor.server.http.HttpServer;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * A small application, found on the class path as an application is, so the
 * <code>describe</code> goal compiles it as a build does.
 *
 * @author Daniel Sagenschneider
 */
public class DescribedApplication implements OfficeExtensionServiceFactory, OfficeExtensionService {

	/**
	 * Table the application keeps its orders in.
	 */
	public static final String TABLE = "orders";

	/**
	 * System property making the application active, which the
	 * <code>describe</code> goal passes on to the JVM describing it. So lambda's
	 * other tests never see it.
	 */
	public static final String ACTIVE_PROPERTY = "officecloud.test.described";

	private static boolean isActive() {
		return Boolean.getBoolean(ACTIVE_PROPERTY);
	}

	/**
	 * Serves requests.
	 */
	public static class Orders {
		public void service(ServerHttpConnection connection, KeyValueStore store) {
			// Not run, only compiled
		}
	}

	@Override
	public OfficeExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extendOffice(OfficeArchitect officeArchitect, OfficeExtensionContext context) throws Exception {
		if (!isActive()) {
			return;
		}
		officeArchitect.enableAutoWireObjects();
		OfficeManagedObjectSource store = officeArchitect.addOfficeManagedObjectSource("STORE",
				KeyValueStoreManagedObjectSource.class.getName());
		store.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_TABLE, TABLE);
		store.addOfficeManagedObject("STORE", ManagedObjectScope.THREAD);
		officeArchitect.addOfficeSection("SERVICE", ClassSectionSource.class.getName(), Orders.class.getName());
	}

	/**
	 * Serves the application over HTTP, so it is hosted on Lambda.
	 */
	public static class Server implements OfficeFloorExtensionServiceFactory, OfficeFloorExtensionService {

		@Override
		public OfficeFloorExtensionService createService(ServiceContext context) throws Throwable {
			return this;
		}

		@Override
		public void extendOfficeFloor(OfficeFloorDeployer officeFloorDeployer, OfficeFloorExtensionContext context)
				throws Exception {
			if (!isActive()) {
				return;
			}
			DeployedOffice office = officeFloorDeployer.getDeployedOffice(ApplicationOfficeFloorSource.OFFICE_NAME);
			new HttpServer(office.getDeployedOfficeInput("SERVICE", "service"), officeFloorDeployer, context);
		}
	}

}
