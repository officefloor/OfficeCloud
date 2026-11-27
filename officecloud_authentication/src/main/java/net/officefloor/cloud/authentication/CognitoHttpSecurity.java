package net.officefloor.cloud.authentication;

import java.util.function.Consumer;

import net.officefloor.compile.properties.PropertyConfigurable;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeSection;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.ClassSectionSource;
import net.officefloor.web.build.WebArchitect;
import net.officefloor.web.jwt.DefaultJwtChallengeSectionSource;
import net.officefloor.web.jwt.JwtHttpSecuritySource;
import net.officefloor.web.jwt.jwks.JwksSectionSource;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityBuilder;

/**
 * <p>
 * Configures OfficeFloor's JWT security to accept Cognito access tokens.
 * <p>
 * Adds the {@link CognitoLogin} and its signing keys, maps Cognito groups to
 * roles, and answers missing, invalid or expired tokens with
 * <code>401</code>. A {@link net.officefloor.cloud.secrets.Secrets} managed
 * object must also be available, for the app client secret.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoHttpSecurity {

	/**
	 * Adds Cognito security.
	 *
	 * @param name          Name of the security.
	 * @param security      {@link HttpSecurityArchitect}.
	 * @param office        {@link OfficeArchitect}.
	 * @param configuration Configures the {@link CognitoLoginManagedObjectSource}
	 *                      properties, such as the user pool and client.
	 * @return {@link HttpSecurityBuilder} for the security.
	 */
	public static HttpSecurityBuilder addCognitoSecurity(String name, HttpSecurityArchitect security,
			OfficeArchitect office, Consumer<PropertyConfigurable> configuration) {

		// Sign in, configured once
		OfficeManagedObjectSource login = office.addOfficeManagedObjectSource(name + "_LOGIN",
				CognitoLoginManagedObjectSource.class.getName());
		configuration.accept(login);
		login.addOfficeManagedObject(name + "_LOGIN", ManagedObjectScope.THREAD);
		office.addOfficeManagedObjectSource(name + "_JWKS", CognitoJwksRetrieverManagedObjectSource.class.getName())
				.addOfficeManagedObject(name + "_JWKS", ManagedObjectScope.THREAD);

		// JWT security with Cognito claims
		HttpSecurityBuilder jwt = security.addHttpSecurity(name, JwtHttpSecuritySource.class.getName());
		jwt.addProperty(JwtHttpSecuritySource.PROPERTY_CLAIMS_CLASS, CognitoClaims.class.getName());

		// Signing keys from Cognito
		OfficeSection keys = office.addOfficeSection(name + "_KEYS", JwksSectionSource.class.getName(), null);
		office.link(jwt.getOutput(JwtHttpSecuritySource.Flows.RETRIEVE_KEYS.name()),
				keys.getOfficeSectionInput(JwksSectionSource.INPUT));

		// Roles from Cognito groups
		OfficeSection roles = office.addOfficeSection(name + "_ROLES", ClassSectionSource.class.getName(),
				CognitoRoleCollector.class.getName());
		office.link(jwt.getOutput(JwtHttpSecuritySource.Flows.RETRIEVE_ROLES.name()),
				roles.getOfficeSectionInput("collectRoles"));

		// Missing, invalid or expired tokens
		OfficeSection challenge = office.addOfficeSection(name + "_CHALLENGE",
				DefaultJwtChallengeSectionSource.class.getName(), null);
		for (JwtHttpSecuritySource.Flows flow : new JwtHttpSecuritySource.Flows[] {
				JwtHttpSecuritySource.Flows.NO_JWT, JwtHttpSecuritySource.Flows.INVALID_JWT,
				JwtHttpSecuritySource.Flows.EXPIRED_JWT }) {
			office.link(jwt.getOutput(flow.name()), challenge.getOfficeSectionInput(flow.name()));
		}

		return jwt;
	}

	/**
	 * <p>
	 * Adds the standard sign in endpoints of {@link CognitoLoginEndpoints} under
	 * the base path:
	 * <ul>
	 * <li><code>POST &lt;base&gt;/login</code></li>
	 * <li><code>POST &lt;base&gt;/refresh</code></li>
	 * <li><code>POST &lt;base&gt;/logout</code></li>
	 * <li><code>GET &lt;base&gt;/me</code></li>
	 * </ul>
	 * Use with {@link #addCognitoSecurity}.
	 *
	 * @param basePath Base path, such as <code>/auth</code>.
	 * @param web      {@link WebArchitect}.
	 * @param office   {@link OfficeArchitect}.
	 */
	public static void addLoginEndpoints(String basePath, WebArchitect web, OfficeArchitect office) {
		String base = basePath.endsWith("/") ? basePath.substring(0, basePath.length() - 1) : basePath;
		OfficeSection endpoints = office.addOfficeSection("COGNITO_LOGIN_ENDPOINTS",
				ClassSectionSource.class.getName(), CognitoLoginEndpoints.class.getName());
		String[][] routes = { { "POST", "/login", "login" }, { "POST", "/refresh", "refresh" },
				{ "POST", "/logout", "logout" }, { "GET", "/me", "me" } };
		for (String[] route : routes) {
			office.link(web.getHttpInput(false, route[0], base + route[1]).getInput(),
					endpoints.getOfficeSectionInput(route[2]));
		}
	}

	/**
	 * All access via static methods.
	 */
	private CognitoHttpSecurity() {
	}

}
