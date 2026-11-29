package net.officefloor.cloud.cloudformation;

import java.util.Map;

/**
 * <p>
 * A part of the model several modules or components add to, such as the
 * CloudFront distribution, saved in a component's definition as plain data.
 * <p>
 * Loading the definition adds the data again through the part's own methods,
 * so the part is worked out again from every component's additions.
 *
 * @author Daniel Sagenschneider
 */
public interface ModelPart {

	/**
	 * Obtains the id the part is saved under, such as <code>front-door</code>.
	 *
	 * @return Id.
	 */
	String getPartId();

	/**
	 * Saves what was added to the part, as plain data.
	 *
	 * @return JSON ready data.
	 */
	Map<String, Object> save();

}
