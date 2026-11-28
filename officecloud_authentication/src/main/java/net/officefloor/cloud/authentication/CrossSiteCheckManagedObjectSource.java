package net.officefloor.cloud.authentication;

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
	 * <code>https://app.example.com</code>. Needed behind CloudFront. If not set,
	 * the <code>Origin</code> is compared with the <code>Host</code>.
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
