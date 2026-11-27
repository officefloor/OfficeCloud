package net.officefloor.cloud.authentication;

import net.officefloor.plugin.section.clazz.Parameter;
import net.officefloor.web.jwt.role.JwtRoleCollector;

/**
 * <p>
 * Provides the roles of a Cognito user to OfficeFloor's JWT security.
 * <p>
 * Roles are the user's Cognito groups. Tokens that are not access tokens for
 * this user pool and client are refused.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoRoleCollector {

	/**
	 * Collects the roles.
	 *
	 * @param collector {@link JwtRoleCollector}.
	 * @param login     {@link CognitoLogin}.
	 */
	public void collectRoles(@Parameter JwtRoleCollector<CognitoClaims> collector, CognitoLogin login) {
		try {
			collector.setRoles(login.checkClaims(collector.getClaims()));
		} catch (IllegalArgumentException ex) {
			collector.setFailure(ex);
		}
	}

}
