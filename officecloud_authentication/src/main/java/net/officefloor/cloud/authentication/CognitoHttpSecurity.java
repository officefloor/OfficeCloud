package net.officefloor.cloud.authentication;

import java.util.function.Consumer;

import net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.compile.properties.PropertyConfigurable;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObject;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeSection;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.ClassSectionSource;
import net.officefloor.web.build.WebArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityBuilder;

/**
 * <p>
 * Configures sign in with Cognito, through sessions held on the server.
 * <p>
 * Adds the {@link CognitoLogin}, the {@link CognitoSessions} kept in a
 * {@link KeyValueStore} table, and the {@link CognitoSessionHttpSecuritySource}.
 * Cognito groups are the roles, and requests without a valid session are
 * answered with <code>401</code>. A {@link net.officefloor.cloud.secrets.Secrets}
 * managed object must also be available, for the app client secret.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoHttpSecurity {

	/**
	 * Default name of the table holding the sessions.
	 */
	public static final String DEFAULT_SESSIONS_TABLE = "officecloud_sessions";

	/**
	 * Adds Cognito security, with sessions in the default table.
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
		return addCognitoSecurity(name, DEFAULT_SESSIONS_TABLE, security, office, configuration);
	}

	/**
	 * Adds Cognito security.
	 *
	 * @param name          Name of the security.
	 * @param sessionsTable Name of the {@link KeyValueStore} table holding the
	 *                      sessions.
	 * @param security      {@link HttpSecurityArchitect}.
	 * @param office        {@link OfficeArchitect}.
	 * @param configuration Configures the {@link CognitoLoginManagedObjectSource}
	 *                      properties, such as the user pool and client.
	 * @return {@link HttpSecurityBuilder} for the security.
	 */
	public static HttpSecurityBuilder addCognitoSecurity(String name, String sessionsTable,
			HttpSecurityArchitect security, OfficeArchitect office, Consumer<PropertyConfigurable> configuration) {

		// Sign in, configured once
		OfficeManagedObjectSource loginMos = office.addOfficeManagedObjectSource(name + "_LOGIN",
				CognitoLoginManagedObjectSource.class.getName());
		configuration.accept(loginMos);
		OfficeManagedObject login = loginMos.addOfficeManagedObject(name + "_LOGIN", ManagedObjectScope.THREAD);

		// Store of sessions, qualified so it is not mistaken for the application's
		OfficeManagedObjectSource storeMos = office.addOfficeManagedObjectSource(name + "_SESSION_STORE",
				KeyValueStoreManagedObjectSource.class.getName());
		storeMos.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_TABLE, sessionsTable);
		OfficeManagedObject store = storeMos.addOfficeManagedObject(name + "_SESSION_STORE",
				ManagedObjectScope.THREAD);
		store.addTypeQualification(name + "_SESSIONS", KeyValueStore.class.getName());

		// Sessions
		OfficeManagedObject sessions = office
				.addOfficeManagedObjectSource(name + "_SESSIONS", CognitoSessionsManagedObjectSource.class.getName())
				.addOfficeManagedObject(name + "_SESSIONS", ManagedObjectScope.THREAD);
		office.link(sessions.getOfficeManagedObjectDependency(CognitoSessionsManagedObjectSource.Dependencies.STORE.name()),
				store);
		office.link(sessions.getOfficeManagedObjectDependency(CognitoSessionsManagedObjectSource.Dependencies.LOGIN.name()),
				login);

		// Security from the session cookie
		return security.addHttpSecurity(name, CognitoSessionHttpSecuritySource.class.getName());
	}

	/**
	 * <p>
	 * Adds the standard sign in endpoints of {@link CognitoLoginEndpoints} under
	 * the base path:
	 * <ul>
	 * <li><code>POST &lt;base&gt;/login</code></li>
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
		String[][] routes = { { "POST", "/login", "login" }, { "POST", "/logout", "logout" }, { "GET", "/me", "me" } };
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
