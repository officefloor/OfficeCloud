package net.officefloor.cloud.authentication;

import java.util.HashSet;
import java.util.List;

import net.officefloor.web.jwt.JwtHttpAccessControl;
import net.officefloor.web.security.scheme.HttpAccessControlImpl;

/**
 * Access control of a user signed in with Cognito. Cognito groups are the
 * roles.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoAccessControl extends HttpAccessControlImpl implements JwtHttpAccessControl<CognitoClaims> {

	private static final long serialVersionUID = 1L;

	/**
	 * Authentication scheme.
	 */
	public static final String AUTHENTICATION_SCHEME = "Session";

	/**
	 * {@link CognitoClaims}.
	 */
	private final CognitoClaims claims;

	/**
	 * Instantiate.
	 *
	 * @param claims {@link CognitoClaims}.
	 * @param groups Cognito groups, used as roles.
	 */
	public CognitoAccessControl(CognitoClaims claims, List<String> groups) {
		super(AUTHENTICATION_SCHEME, claims.getSubject(), new HashSet<>(groups));
		this.claims = claims;
	}

	/*
	 * ================== JwtHttpAccessControl ====================
	 */

	@Override
	public CognitoClaims getClaims() {
		return this.claims;
	}

}
