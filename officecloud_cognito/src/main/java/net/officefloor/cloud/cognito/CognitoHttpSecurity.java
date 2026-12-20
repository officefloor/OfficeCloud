package net.officefloor.cloud.cognito;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.WebAcl;
import net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource;
import net.officefloor.cloud.cognito.captcha.AltchaCaptchaManagedObjectSource;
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
		OfficeManagedObjectSource sessionsMos = office.addOfficeManagedObjectSource(name + "_SESSIONS",
				CognitoSessionsManagedObjectSource.class.getName());
		sessionsMos.addProperty(CognitoSessionsManagedObjectSource.PROPERTY_TABLE, sessionsTable);
		OfficeManagedObject sessions = sessionsMos.addOfficeManagedObject(name + "_SESSIONS",
				ManagedObjectScope.THREAD);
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
	 * <li><code>POST &lt;base&gt;/logout</code></li>
	 * <li><code>GET &lt;base&gt;/me</code></li>
	 * <li><code>GET &lt;base&gt;/login/{provider}</code>, to sign in through a
	 * third party provider such as Google</li>
	 * <li><code>GET &lt;base&gt;/callback</code>, where Cognito returns the
	 * browser after a third party sign in</li>
	 * </ul>
	 * Then each {@link SignInPlugIn} on the class path adds its own under the
	 * same path, such as signing in with a user name and password.
	 * Use with {@link #addCognitoSecurity}.
	 *
	 * @param basePath Base path, such as <code>/auth</code>.
	 * @param web      {@link WebArchitect}.
	 * @param office   {@link OfficeArchitect}.
	 */
	public static void addLoginEndpoints(String basePath, WebArchitect web, OfficeArchitect office) {
		String base = basePath.endsWith("/") ? basePath.substring(0, basePath.length() - 1) : basePath;
		Map<Class<?>, OfficeSection> sections = new HashMap<>();
		SignInEndpoints endpoints = new SignInEndpoints() {

			@Override
			public String getBasePath() {
				return base;
			}

			@Override
			public void endpoint(String method, String path, Class<?> endpoint, String step) {
				OfficeSection section = sections.computeIfAbsent(endpoint,
						(type) -> office.addOfficeSection("COGNITO_LOGIN_" + type.getSimpleName().toUpperCase(),
								ClassSectionSource.class.getName(), type.getName()));
				office.link(web.getHttpInput(false, method, base + path).getInput(),
						section.getOfficeSectionInput(step));
			}

			@Override
			public void rateLimit(String name, int limit, String method, List<String> paths) {
				AwsDeployment.getCurrent().ifPresent((deployment) -> WebAcl.of(deployment.getTemplate())
						.rateLimit(name, limit, method, paths.stream().map((path) -> base + path).toList()));
			}

			@Override
			public void seedSignIn(String path) {
				AwsDeployment.getCurrent().ifPresent((deployment) -> deployment.getTemplate()
						.signIn("cognito-login" + base.replace('/', '-'), base + path));
			}
		};

		// Shared by every way of signing in, then each on the class path
		baseEndpoints(endpoints);
		List<SignInPlugIn> plugIns = SignInPlugIns.load(classLoader());
		for (SignInPlugIn plugIn : plugIns) {
			plugIn.endpoints(endpoints);
		}

		// Each way an administrator of the live application is made
		AwsDeployment.getCurrent().ifPresent((deployment) -> administratorWays(deployment.getTemplate(), base, plugIns));
	}

	/**
	 * Declares each way an administrator of the live application is made, from
	 * the plug ins: a user name and password, and a sign in through each
	 * provider, found by the session it makes.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param base     Base path of the sign in endpoints.
	 * @param plugIns  {@link SignInPlugIn} instances.
	 */
	public static void administratorWays(CloudFormationTemplate template, String base, List<SignInPlugIn> plugIns) {
		for (SignInPlugIn plugIn : plugIns) {
			if (plugIn.isAdministratorByPassword()) {
				template.administratorWay(plugIn.getId(), "User name and password", null, CognitoUsersDeployment.TYPE,
						Map.of(CognitoUsersDeployment.MODE, CognitoUsersDeployment.MODE_ADMINISTRATOR));
			}
			plugIn.getSignInProvider().ifPresent((provider) -> template.administratorWay(provider.getId(),
					provider.getLabel(), base + "/login/" + provider.getId(), CognitoUsersDeployment.TYPE,
					Map.of(CognitoUsersDeployment.MODE, CognitoUsersDeployment.MODE_SIGNED_IN)));
		}
	}

	/**
	 * Adds the endpoints shared by every way of signing in: signing out, the
	 * person signed in, and the code flow through a provider. So a
	 * {@link SignInPlugIn}'s own are checked against them.
	 *
	 * @param endpoints {@link SignInEndpoints}.
	 */
	public static void baseEndpoints(SignInEndpoints endpoints) {
		endpoints.endpoint("POST", "/logout", CognitoLoginEndpoints.class, "logout");
		endpoints.endpoint("GET", "/me", CognitoLoginEndpoints.class, "me");
		endpoints.endpoint("GET", "/login/{provider}", CognitoLoginEndpoints.class, "signIn");
		endpoints.endpoint("GET", "/callback", CognitoLoginEndpoints.class, "callback");
	}

	/**
	 * Obtains the {@link ClassLoader} to find the {@link SignInPlugIn} instances
	 * with.
	 *
	 * @return {@link ClassLoader}.
	 */
	static ClassLoader classLoader() {
		ClassLoader context = Thread.currentThread().getContextClassLoader();
		return (context != null) ? context : CognitoHttpSecurity.class.getClassLoader();
	}

	/**
	 * All access via static methods.
	 */
	private CognitoHttpSecurity() {
	}

}
