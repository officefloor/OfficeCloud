package net.officefloor.cloud.authentication;

import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;

/**
 * {@link ManagedObjectSource} providing the {@link CrossSiteCheck}.
 *
 * @author Daniel Sagenschneider
 */
public class CrossSiteCheckManagedObjectSource extends AbstractManagedObjectSource<None, None>
		implements ManagedObject {

	/**
	 * Property for the application's origins, separated by commas, such as
	 * <code>https://app.example.com</code>. If not set, the application's address
	 * the deployer gives is used behind CloudFront, and otherwise the
	 * <code>Origin</code> is compared with the <code>Host</code>.
	 */
	public static final String PROPERTY_ORIGINS = "origins";

	/**
	 * {@link CrossSiteCheck}.
	 */
	private CrossSiteCheck check;

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		String origins = context.getManagedObjectSourceContext().getProperty(PROPERTY_ORIGINS, null);
		if (origins == null) {
			origins = FrontDoor.runningOrigin().orElse(null);
		}
		this.check = new CrossSiteCheck(CrossSiteCheck.parseOrigins(origins));
		context.setObjectClass(CrossSiteCheck.class);
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return this;
	}

	/*
	 * ======================= ManagedObject ===========================
	 */

	@Override
	public Object getObject() throws Throwable {
		return this.check;
	}

}
