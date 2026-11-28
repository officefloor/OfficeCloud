package net.officefloor.cloud.authentication;

import java.util.function.Consumer;

import net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource;
import net.officefloor.cloud.authentication.captcha.AltchaCaptchaManagedObjectSource;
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
		return addCognitoSecurity(name, sessionsTable, null, security, office, configuration);
	}

	/**
	 * Adds Cognito security.
	 *
	 * @param name          Name of the security.
	 * @param sessionsTable Name of the {@link KeyValueStore} table holding the
	 *                      sessions.
	 * @param origins       The application's origins, separated by commas, such as
	 *                      <code>https://app.example.com</code>. Needed behind
	 *                      CloudFront. <code>null</code> to compare the
	 *                      <code>Origin</code> with the <code>Host</code>.
	 * @param security      {@link HttpSecurityArchitect}.
	 * @param office        {@link OfficeArchitect}.
	 * @param configuration Configures the {@link CognitoLoginManagedObjectSource}
	 *                      properties, such as the user pool and client.
	 * @return {@link HttpSecurityBuilder} for the security.
	 */
	public static HttpSecurityBuilder addCognitoSecurity(String name, String sessionsTable, String origins,
			HttpSecurityArchitect security, OfficeArchitect office, Consumer<PropertyConfigurable> configuration) {

		// Check for requests from other sites
		OfficeManagedObjectSource crossSiteMos = office.addOfficeManagedObjectSource(name + "_CROSS_SITE_CHECK",
				CrossSiteCheckManagedObjectSource.class.getName());
		if (origins != null) {
			crossSiteMos.addProperty(CrossSiteCheckManagedObjectSource.PROPERTY_ORIGINS, origins);
		}
		crossSiteMos.addOfficeManagedObject(name + "_CROSS_SITE_CHECK", ManagedObjectScope.THREAD);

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

		// CAPTCHA for self sign up, recording used solutions in the same store
		OfficeManagedObject captcha = office
				.addOfficeManagedObjectSource(name + "_CAPTCHA", AltchaCaptchaManagedObjectSource.class.getName())
				.addOfficeManagedObject(name + "_CAPTCHA", ManagedObjectScope.THREAD);
		office.link(captcha.getOfficeManagedObjectDependency(
				AltchaCaptchaManagedObjectSource.Dependencies.STORE.name()), store);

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
	 * <li><code>GET &lt;base&gt;/login/{provider}</code>, to sign in through a
	 * third party provider such as Google</li>
	 * <li><code>GET &lt;base&gt;/callback</code>, where Cognito returns the
	 * browser after a third party sign in</li>
	 * <li><code>POST &lt;base&gt;/login/mfa</code>, to finish signing in with an
	 * authenticator code</li>
	 * <li><code>GET &lt;base&gt;/mfa</code>, <code>POST &lt;base&gt;/mfa/setup</code>,
	 * <code>POST &lt;base&gt;/mfa/confirm</code> and
	 * <code>POST &lt;base&gt;/mfa/disable</code>, to manage the signed in user's
	 * authenticator app</li>
	 * <li><code>POST &lt;base&gt;/login/password</code>, to set a password on
	 * first signing in after an invitation</li>
	 * <li><code>POST &lt;base&gt;/signup</code>, <code>/signup/confirm</code> and
	 * <code>/signup/resend</code>, when users may sign themselves up</li>
	 * <li><code>POST &lt;base&gt;/password/forgot</code>,
	 * <code>/password/reset</code> and <code>/password/change</code></li>
	 * <li><code>GET &lt;base&gt;/captcha</code>, the challenge to solve before
	 * signing up</li>
	 * <li><code>POST &lt;base&gt;/users</code>, for an administrator to invite a
	 * user</li>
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
		String[][] routes = { { "POST", "/login", "login" }, { "POST", "/logout", "logout" }, { "GET", "/me", "me" },
				{ "GET", "/login/{provider}", "signIn" }, { "GET", "/callback", "callback" },
				{ "POST", "/login/mfa", "loginMfa" }, { "GET", "/mfa", "mfa" }, { "POST", "/mfa/setup", "mfaSetup" },
				{ "POST", "/mfa/confirm", "mfaConfirm" }, { "POST", "/mfa/disable", "mfaDisable" },
				{ "POST", "/login/password", "loginPassword" }, { "POST", "/signup", "signUp" },
				{ "POST", "/signup/confirm", "signUpConfirm" }, { "POST", "/signup/resend", "signUpResend" },
				{ "POST", "/password/forgot", "passwordForgot" }, { "POST", "/password/reset", "passwordReset" },
				{ "POST", "/password/change", "passwordChange" }, { "GET", "/captcha", "captcha" },
				{ "POST", "/users", "inviteUser" } };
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
