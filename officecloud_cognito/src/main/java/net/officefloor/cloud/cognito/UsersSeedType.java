package net.officefloor.cloud.cognito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.SeedType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GroupType;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Loads the users a user pool starts with when the application runs locally,
 * from <code>users/&lt;user pool&gt;.json</code> of the application's seed
 * folder, so the person can sign in as each to try the application.
 * <p>
 * The file holds each user name with its password and groups:
 *
 * <pre>
 * {
 *   "alice": { "password": "try-it-locally", "groups": [ "admin" ], "email": "alice@example.com" },
 *   "bob": { "password": "try-it-locally" }
 * }
 * </pre>
 *
 * An email is optional. Given, it is the user's, already confirmed, so codes
 * are sent to it, such as to reset a forgotten password, which running locally
 * shows on the page standing in for email.
 *
 * Seed data is only ever loaded into AWS Emulator, never deployed to AWS, so
 * these passwords are for trying the application only, never a real person's.
 * Each user is made ready to sign in, with no new password to set. Each group must be a role of the user pool, as on AWS.
 *
 * @author Daniel Sagenschneider
 */
public class UsersSeedType implements SeedType {

	/**
	 * Type of the seed.
	 */
	public static final String TYPE = "users";

	/**
	 * Folder of the seed folder holding each user pool's users.
	 */
	public static final String FOLDER = "users";

	/**
	 * Setting naming the user pool, as {@link CognitoUsersDeployment#USER_POOL}.
	 */
	public static final String USER_POOL_SETTING = CognitoUsersDeployment.USER_POOL;

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * A seeded user.
	 *
	 * @param username User name.
	 * @param password Password, for trying the application locally only.
	 * @param groups   Groups, being its roles.
	 * @param email    Email, already confirmed, or <code>null</code> for none.
	 */
	public static record User(String username, String password, List<String> groups, String email) {

		/**
		 * Instantiate with no email.
		 *
		 * @param username User name.
		 * @param password Password, for trying the application locally only.
		 * @param groups   Groups, being its roles.
		 */
		public User(String username, String password, List<String> groups) {
			this(username, password, groups, null);
		}

		@Override
		public String toString() {
			return "User " + this.username + " " + this.groups; // never the password
		}
	}

	/**
	 * Obtains the file holding a user pool's users.
	 *
	 * @param seed     The application's seed folder.
	 * @param userPool Name of the user pool.
	 * @return File, which may not exist.
	 */
	public static Path seedFile(Path seed, String userPool) {
		return seed.resolve(FOLDER).resolve(userPool + ".json");
	}

	/**
	 * Reads a user pool's users, checking their format. Never says a password.
	 *
	 * @param file File of the users.
	 * @return Users, in the file's order.
	 * @throws IllegalArgumentException If not in the format.
	 * @throws Exception                If fails to read.
	 */
	public static List<User> read(Path file) throws Exception {
		String name = file.getFileName().toString();
		JsonNode root;
		try {
			root = mapper.readTree(Files.readString(file));
		} catch (JacksonException ex) {
			throw new IllegalArgumentException("Seed users " + name + " is not JSON: " + ex.getOriginalMessage());
		}
		if ((root == null) || !root.isObject()) {
			throw new IllegalArgumentException(
					"Seed users " + name + " must be an object of each user name with its password and groups");
		}
		List<User> users = new ArrayList<>();
		for (Map.Entry<String, JsonNode> entry : root.properties()) {
			String username = entry.getKey();
			String problem = CognitoUsersDeployment.checkUsername(username);
			if (problem != null) {
				throw new IllegalArgumentException("Seed users " + name + " user name " + username + ": " + problem);
			}
			JsonNode user = entry.getValue();
			if (!user.isObject()) {
				throw new IllegalArgumentException("Seed users " + name + " user " + username
						+ " must be an object of its password and groups");
			}
			for (Map.Entry<String, JsonNode> field : user.properties()) {
				if (!Set.of("password", "groups", "email").contains(field.getKey())) {
					throw new IllegalArgumentException("Seed users " + name + " user " + username + " has "
							+ field.getKey() + ", but only password, groups and email");
				}
			}
			JsonNode password = user.get("password");
			if ((password == null) || !password.isString()) {
				throw new IllegalArgumentException(
						"Seed users " + name + " user " + username + " needs its password, as text");
			}
			problem = CognitoUsersDeployment.checkPassword(password.asString(),
					CognitoUserPoolSettings.MINIMUM_PASSWORD_LENGTH);
			if (problem != null) {
				throw new IllegalArgumentException(
						"Seed users " + name + " user " + username + " password: " + problem);
			}
			List<String> groups = new ArrayList<>();
			JsonNode listed = user.get("groups");
			if (listed != null) {
				if (!listed.isArray()) {
					throw new IllegalArgumentException(
							"Seed users " + name + " user " + username + " groups must be a list of text");
				}
				for (JsonNode group : listed) {
					if (!group.isString() || group.asString().isBlank()) {
						throw new IllegalArgumentException(
								"Seed users " + name + " user " + username + " groups must be a list of text");
					}
					groups.add(group.asString());
				}
			}
			JsonNode email = user.get("email");
			if ((email != null) && (!email.isString() || !email.asString().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"))) {
				throw new IllegalArgumentException(
						"Seed users " + name + " user " + username + " email must be an email address, as text");
			}
			users.add(new User(username, password.asString(), groups, (email == null) ? null : email.asString()));
		}
		return users;
	}

	/*
	 * ====================== SeedType ========================
	 */

	@Override
	public String getType() {
		return TYPE;
	}

	@Override
	public void load(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception {
		String userPool = (String) settings.get(USER_POOL_SETTING);
		if ((userPool == null) || userPool.isBlank()) {
			throw new IllegalArgumentException("Seed of users needs its " + USER_POOL_SETTING);
		}
		Path file = seedFile(seed, userPool);
		if (!Files.isRegularFile(file)) {
			return; // starts with no users
		}
		List<User> users = read(file);
		String poolId = CognitoUsersDeployment.poolId(settings, context);
		try (CognitoIdentityProviderClient cognito = CognitoUsersDeployment.cognito(context)) {

			// Each group must be a role, as on AWS
			Set<String> roles = new TreeSet<>();
			cognito.listGroupsPaginator((request) -> request.userPoolId(poolId)).groups().stream()
					.map(GroupType::groupName).forEach(roles::add);
			Map<String, String> unknown = new LinkedHashMap<>();
			for (User user : users) {
				for (String group : user.groups()) {
					if (!roles.contains(group)) {
						unknown.putIfAbsent(group, user.username());
					}
				}
			}
			if (!unknown.isEmpty()) {
				Map.Entry<String, String> first = unknown.entrySet().iterator().next();
				throw new IllegalArgumentException("Seed users " + file.getFileName() + " user " + first.getValue()
						+ " has group " + first.getKey() + ", which is not a role of the application. Its roles are "
						+ roles);
			}

			// Ready to sign in. A run loads into a user pool just made, so a user
			// already there keeps its password, as the pool refuses one used before.
			for (User user : users) {
				if (CognitoUsersDeployment.createIfMissing(cognito, poolId, user.username())) {
					CognitoUsersDeployment.setPassword(cognito, poolId, user.username(), user.password());
				}
				if (user.email() != null) {
					cognito.adminUpdateUserAttributes((request) -> request.userPoolId(poolId).username(user.username())
							.userAttributes(AttributeType.builder().name("email").value(user.email()).build(),
									AttributeType.builder().name("email_verified").value("true").build()));
				}
				for (String group : user.groups()) {
					cognito.adminAddUserToGroup(
							(request) -> request.userPoolId(poolId).username(user.username()).groupName(group));
				}
			}
		}
	}

}
