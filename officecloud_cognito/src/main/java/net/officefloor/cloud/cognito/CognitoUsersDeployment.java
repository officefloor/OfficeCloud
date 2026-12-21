package net.officefloor.cloud.cognito;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.cloudformation.AdministratorWay;
import net.officefloor.cloud.cloudformation.AfterDeploymentAsk;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.AfterDeploymentType;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException;

/**
 * <p>
 * Makes the users of a deployed application, with no email, so the person
 * never leaves the tool they deploy from.
 * <p>
 * When deploying, while the application has no administrator, it asks for the
 * first administrator's user name and password, and creates that user in the
 * administrator role the application names. Deploying again never changes a
 * password.
 * <p>
 * Run again with the setting {@link #MODE} of {@link #MODE_USER}, such as by
 * <code>officebuild:user</code> from OfficeBuild, it adds a user or sets a new password for one,
 * optionally as an administrator.
 * <p>
 * Passwords go from the person to Cognito in memory only: never saved, shown or
 * logged.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoUsersDeployment implements AfterDeploymentType {

	/**
	 * Type of the work.
	 */
	public static final String TYPE = "cognito-users";

	/**
	 * Setting of the name of the user pool.
	 */
	public static final String USER_POOL = "UserPool";

	/**
	 * Setting of the administrator role, the Cognito group.
	 */
	public static final String ADMIN_ROLE = "AdminRole";

	/**
	 * Setting of the fewest characters a password may have.
	 */
	public static final String MINIMUM_PASSWORD_LENGTH = "MinimumPasswordLength";

	/**
	 * Setting of whether the first administrator may be made with a password as
	 * the application deploys, only when a plug in signs in by one. True when
	 * not set.
	 */
	public static final String PASSWORD_ADMINISTRATOR = "PasswordAdministrator";

	/**
	 * Setting of what to do. Making the first administrator when absent.
	 */
	public static final String MODE = "Mode";

	/**
	 * {@link #MODE} adding a user or setting a new password for one.
	 */
	public static final String MODE_USER = "user";

	/**
	 * {@link #MODE} making an administrator with a user name and password, made
	 * if missing.
	 */
	public static final String MODE_ADMINISTRATOR = "administrator";

	/**
	 * {@link #MODE} making the user signed in an administrator, as found by
	 * their session, given as {@link AdministratorWay#SIGNED_IN_ANSWER}.
	 */
	public static final String MODE_SIGNED_IN = "signed-in";

	/**
	 * Answer of the first administrator's user name.
	 */
	public static final String ADMINISTRATOR_USERNAME = "administrator.username";

	/**
	 * Answer of the first administrator's password.
	 */
	public static final String ADMINISTRATOR_PASSWORD = "administrator.password";

	/**
	 * Default user name of the first administrator.
	 */
	public static final String DEFAULT_ADMINISTRATOR = "admin";

	/**
	 * Answer of the user name, for {@link #MODE_USER}.
	 */
	public static final String USER_USERNAME = "user.username";

	/**
	 * Answer of the password, for {@link #MODE_USER}.
	 */
	public static final String USER_PASSWORD = "user.password";

	/**
	 * Answer of whether the user is an administrator, <code>yes</code> or
	 * <code>no</code>, for {@link #MODE_USER}.
	 */
	public static final String USER_ADMINISTRATOR = "user.administrator";

	/**
	 * Most characters Cognito allows in a password.
	 */
	private static final int MAXIMUM_PASSWORD_LENGTH = 256;

	/**
	 * Describes the work, alongside the user pool.
	 *
	 * @param template  {@link CloudFormationTemplate}.
	 * @param userPool  Name of the user pool.
	 * @param adminRole Administrator role the application names.
	 */
	public static void describe(CloudFormationTemplate template, String userPool, String adminRole) {
		describe(template, userPool, adminRole, true);
	}

	/**
	 * Describes the work, alongside the user pool.
	 *
	 * @param template                {@link CloudFormationTemplate}.
	 * @param userPool                Name of the user pool.
	 * @param adminRole               Administrator role the application names.
	 * @param isPasswordAdministrator Whether the first administrator may be
	 *                                made with a password as it deploys.
	 */
	public static void describe(CloudFormationTemplate template, String userPool, String adminRole,
			boolean isPasswordAdministrator) {
		template.afterDeployment(TYPE + ":" + userPool, TYPE, Map.of(USER_POOL, userPool, ADMIN_ROLE, adminRole,
				MINIMUM_PASSWORD_LENGTH, CognitoUserPoolSettings.MINIMUM_PASSWORD_LENGTH, PASSWORD_ADMINISTRATOR,
				isPasswordAdministrator));
	}

	@Override
	public Boolean isAdministratorNeeded(Map<String, Object> settings, AfterDeploymentContext deployed) {
		try (CognitoIdentityProviderClient cognito = cognito(deployed)) {
			return !canAdministratorSignIn(cognito, poolId(settings, deployed), (String) settings.get(ADMIN_ROLE),
					!Boolean.FALSE.equals(settings.get(PASSWORD_ADMINISTRATOR)));
		}
	}

	/**
	 * Checks a user name, as Cognito allows them.
	 */
	static String checkUsername(String username) {
		if (username.isBlank()) {
			return "A user name is needed";
		}
		if (username.length() > 128) {
			return "Use at most 128 characters";
		}
		if (!username.matches("[\\p{L}\\p{M}\\p{S}\\p{N}\\p{P}]+")) {
			return "Use letters, digits and symbols, with no spaces";
		}
		return null;
	}

	/**
	 * Checks a password against the user pool's policy, before anything is
	 * deployed. Never includes the password in what it says.
	 */
	static String checkPassword(String password, int minimumLength) {
		if (password.length() < minimumLength) {
			return "Use at least " + minimumLength + " characters";
		}
		if (password.length() > MAXIMUM_PASSWORD_LENGTH) {
			return "Use at most " + MAXIMUM_PASSWORD_LENGTH + " characters";
		}
		if (!password.equals(password.strip())) {
			return "Do not start or end with a space";
		}
		return null;
	}

	static CognitoIdentityProviderClient cognito(AfterDeploymentContext context) {
		return context
				.configure(CognitoIdentityProviderClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()))
				.build();
	}

	static String poolId(Map<String, Object> settings, AfterDeploymentContext context) {
		return context.getSetting(CognitoUserPoolDeployment.userPoolIdSetting((String) settings.get(USER_POOL)));
	}

	/**
	 * Indicates whether an administrator can still sign in. With sign in by
	 * password, any administrator can. Without it, only one signing in through
	 * a provider the user pool still has, as Cognito names each such user by
	 * its provider, such as <code>Google_1234</code>, so an administrator with
	 * only a password, or only a provider since removed, is not counted.
	 */
	static boolean canAdministratorSignIn(CognitoIdentityProviderClient cognito, String poolId, String adminRole,
			boolean isPassword) {
		if (isPassword) {
			return hasAdministrator(cognito, poolId, adminRole);
		}
		List<String> providers = new java.util.ArrayList<>();
		cognito.listIdentityProvidersPaginator((request) -> request.userPoolId(poolId)).providers()
				.forEach((provider) -> providers.add(provider.providerName().toLowerCase(java.util.Locale.ROOT) + "_"));
		return cognito.listUsersInGroupPaginator((request) -> request.userPoolId(poolId).groupName(adminRole))
				.users().stream().map((user) -> user.username().toLowerCase(java.util.Locale.ROOT))
				.anyMatch((username) -> providers.stream().anyMatch(username::startsWith));
	}

	private static boolean hasAdministrator(CognitoIdentityProviderClient cognito, String poolId, String adminRole) {
		return !cognito.listUsersInGroup((request) -> request.userPoolId(poolId).groupName(adminRole).limit(1)).users()
				.isEmpty();
	}

	/**
	 * Creates the user if missing.
	 *
	 * @return <code>true</code> if created.
	 */
	static boolean createIfMissing(CognitoIdentityProviderClient cognito, String poolId, String username) {
		try {
			cognito.adminGetUser((request) -> request.userPoolId(poolId).username(username));
			return false;
		} catch (UserNotFoundException ex) {
			cognito.adminCreateUser((request) -> request.userPoolId(poolId).username(username)
					.messageAction(MessageActionType.SUPPRESS));
			return true;
		}
	}

	static void setPassword(CognitoIdentityProviderClient cognito, String poolId, String username,
			String password) {
		cognito.adminSetUserPassword(
				(request) -> request.userPoolId(poolId).username(username).password(password).permanent(true));
	}

	/*
	 * ====================== AfterDeploymentType ===========================
	 */

	@Override
	public String getType() {
		return TYPE;
	}

	@Override
	public List<AfterDeploymentAsk> getAsks(Map<String, Object> settings, AfterDeploymentContext deployed) {
		int minimumLength = ((Number) settings.getOrDefault(MINIMUM_PASSWORD_LENGTH,
				CognitoUserPoolSettings.MINIMUM_PASSWORD_LENGTH)).intValue();

		// An administrator, from their sign in or a user name and password
		if (MODE_SIGNED_IN.equals(settings.get(MODE))) {
			return List.of();
		}
		if (MODE_ADMINISTRATOR.equals(settings.get(MODE))) {
			return List.of(new AfterDeploymentAsk(USER_USERNAME, "User name", false, null, (answer) -> checkUsername(answer)),
					new AfterDeploymentAsk(USER_PASSWORD, "Password, at least " + minimumLength + " characters", true,
							null, (answer) -> checkPassword(answer, minimumLength)));
		}

		// Adding a user, or setting a new password
		if (MODE_USER.equals(settings.get(MODE))) {
			return List.of(new AfterDeploymentAsk(USER_USERNAME, "User name", false, null, (answer) -> checkUsername(answer)),
					new AfterDeploymentAsk(USER_PASSWORD, "Password, at least " + minimumLength + " characters", true,
							null, (answer) -> checkPassword(answer, minimumLength)),
					new AfterDeploymentAsk(USER_ADMINISTRATOR, "Administrator, yes or no", false, "no",
							(answer) -> answer.matches("(?i)yes|no") ? null : "Answer yes or no"));
		}

		// First administrator, only while there is none, by password only when signing in by one
		if (Boolean.FALSE.equals(settings.get(PASSWORD_ADMINISTRATOR))) {
			return List.of();
		}
		if (deployed != null) {
			try (CognitoIdentityProviderClient cognito = cognito(deployed)) {
				if (hasAdministrator(cognito, poolId(settings, deployed), (String) settings.get(ADMIN_ROLE))) {
					return List.of();
				}
			}
		}
		return List.of(
				new AfterDeploymentAsk(ADMINISTRATOR_USERNAME, "User name of the first administrator", false,
						DEFAULT_ADMINISTRATOR, (answer) -> checkUsername(answer)),
				new AfterDeploymentAsk(ADMINISTRATOR_PASSWORD,
						"Password of the first administrator, at least " + minimumLength + " characters", true, null,
						(answer) -> checkPassword(answer, minimumLength)));
	}

	@Override
	public void run(Map<String, Object> settings, AfterDeploymentContext context) throws Exception {
		String adminRole = (String) settings.get(ADMIN_ROLE);

		// The user signed in, already in the pool from their sign in
		if (MODE_SIGNED_IN.equals(settings.get(MODE))) {
			String username = context.getAnswer(AdministratorWay.SIGNED_IN_ANSWER)
					.orElseThrow(() -> new IllegalStateException("No one is signed in"));
			String poolId = poolId(settings, context);
			try (CognitoIdentityProviderClient cognito = cognito(context)) {
				cognito.adminAddUserToGroup(
						(request) -> request.userPoolId(poolId).username(username).groupName(adminRole));
				context.progress("Made " + username + " an administrator");
			}
			return;
		}

		// Adding a user, or setting a new password
		boolean isAdministratorWay = MODE_ADMINISTRATOR.equals(settings.get(MODE));
		if (isAdministratorWay || MODE_USER.equals(settings.get(MODE))) {
			String username = context.getAnswer(USER_USERNAME)
					.orElseThrow(() -> new IllegalStateException("No user name given"));
			String password = context.getAnswer(USER_PASSWORD)
					.orElseThrow(() -> new IllegalStateException("No password given for " + username));
			boolean isAdministrator = isAdministratorWay
					|| context.getAnswer(USER_ADMINISTRATOR).orElse("no").equalsIgnoreCase("yes");
			String poolId = poolId(settings, context);
			try (CognitoIdentityProviderClient cognito = cognito(context)) {
				boolean isCreated = createIfMissing(cognito, poolId, username);
				setPassword(cognito, poolId, username, password);
				if (isAdministrator) {
					cognito.adminAddUserToGroup(
							(request) -> request.userPoolId(poolId).username(username).groupName(adminRole));
				}
				context.progress((isCreated ? "Created user " : "Set a new password for user ") + username
						+ (isAdministrator ? ", an administrator" : ""));
			}
			return;
		}

		// First administrator, only when given
		Optional<String> password = Boolean.FALSE.equals(settings.get(PASSWORD_ADMINISTRATOR)) ? Optional.empty()
				: context.getAnswer(ADMINISTRATOR_PASSWORD);
		if (password.isEmpty()) {
			return; // not asked, as there is one, or no answer given
		}
		String username = context.getAnswer(ADMINISTRATOR_USERNAME).orElse(DEFAULT_ADMINISTRATOR);
		String poolId = poolId(settings, context);
		try (CognitoIdentityProviderClient cognito = cognito(context)) {
			boolean isCreated = createIfMissing(cognito, poolId, username);
			if (isCreated) {
				setPassword(cognito, poolId, username, password.get());
			}
			cognito.adminAddUserToGroup((request) -> request.userPoolId(poolId).username(username).groupName(adminRole));
			context.progress(isCreated ? "Created the first administrator " + username
					: "Made " + username + " an administrator. Its password is unchanged");
		}
	}

}
