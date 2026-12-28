package net.officefloor.cloud.cognito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.SeedType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GroupType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserType;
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
 *   "alice": { "password": "try-it-locally", "groups": [ "admin" ], "email": "alice@example.com",
 *              "name": "Alice Baker", "phone": "+61400000000" },
 *   "bob": { "password": "try-it-locally" }
 * }
 * </pre>
 *
 * An email is optional. Given, it is the user's, already confirmed, so codes
 * are sent to it, such as to reset a forgotten password, which running locally
 * shows on the page standing in for email. A name and phone are optional too,
 * the phone with its country code. The first and last name are taken from the
 * name.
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
	 * @param email    Email, or <code>null</code> for none.
	 * @param provider How the user signs in through another provider, or
	 *                 <code>null</code>.
	 * @param person   What more is known of the person.
	 */
	public static record User(String username, String password, List<String> groups, String email,
			Provider provider, Person person) {

		/**
		 * Instantiate, signing in by password.
		 *
		 * @param username User name.
		 * @param password Password, for trying the application locally only.
		 * @param groups   Groups, being its roles.
		 * @param email    Email, already confirmed, or <code>null</code> for none.
		 */
		public User(String username, String password, List<String> groups, String email) {
			this(username, password, groups, email, null, Person.UNKNOWN);
		}

		/**
		 * Instantiate with no email.
		 *
		 * @param username User name.
		 * @param password Password, for trying the application locally only.
		 * @param groups   Groups, being its roles.
		 */
		public User(String username, String password, List<String> groups) {
			this(username, password, groups, null, null, Person.UNKNOWN);
		}

		@Override
		public String toString() {
			return "User " + this.username + " " + this.groups; // never the password, nor the person's details
		}
	}

	/**
	 * What more is known of a user's person.
	 *
	 * @param name            Full name, or <code>null</code>.
	 * @param phone           Phone number, or <code>null</code>.
	 * @param isEmailVerified <code>true</code> if their email is confirmed.
	 */
	public static record Person(String name, String phone, boolean isEmailVerified) {

		private static final Person UNKNOWN = new Person(null, null, true);
	}

	/**
	 * Way a saved user signs in through another provider, such as Google.
	 *
	 * @param name Name of the provider in the user pool, such as
	 *             <code>Google</code>.
	 * @param id   Identifier the provider gives the person.
	 */
	public static record Provider(String name, String id) {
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
		return read(file, false);
	}

	/**
	 * Reads saved users, each with no password, and those signing in through
	 * another provider naming it.
	 *
	 * @param file File of the users, as saved.
	 * @return Users.
	 * @throws Exception If not in the format.
	 */
	public static List<User> readSaved(Path file) throws Exception {
		return read(file, true);
	}

	private static List<User> read(Path file, boolean isSaved) throws Exception {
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
				if (!(isSaved ? Set.of("groups", "email", "emailVerified", "name", "phone", "provider")
						: Set.of("password", "groups", "email", "name", "phone"))
						.contains(field.getKey())) {
					throw new IllegalArgumentException("Seed users " + name + " user " + username + " has "
							+ field.getKey() + ", but only password, groups, email, name and phone");
				}
			}
			JsonNode password = user.get("password");
			if (isSaved) {
				// Passwords are never saved
			} else if ((password == null) || !password.isString()) {
				throw new IllegalArgumentException(
						"Seed users " + name + " user " + username + " needs its password, as text");
			}
			problem = isSaved ? null
					: CognitoUsersDeployment.checkPassword(password.asString(),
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
			JsonNode fullName = user.get("name");
			if ((fullName != null) && (!fullName.isString() || fullName.asString().isBlank())) {
				throw new IllegalArgumentException(
						"Seed users " + name + " user " + username + " name must be their full name, as text");
			}
			JsonNode phone = user.get("phone");
			if ((phone != null) && (!phone.isString() || !phone.asString().matches("\\+[1-9][0-9]{6,14}"))) {
				throw new IllegalArgumentException("Seed users " + name + " user " + username
						+ " phone must be + then the country code and number, only digits, as text");
			}
			Provider provider = null;
			JsonNode through = user.get("provider");
			if (through != null) {
				if (!through.isObject() || !through.path("name").isString() || !through.path("id").isString()) {
					throw new IllegalArgumentException("Seed users " + name + " user " + username
							+ " provider must be an object of its name and id, as text");
				}
				provider = new Provider(through.get("name").asString(), through.get("id").asString());
			}
			users.add(new User(username, isSaved ? null : password.asString(), groups,
					(email == null) ? null : email.asString(), provider,
					new Person((fullName == null) ? null : fullName.asString().strip(),
							(phone == null) ? null : phone.asString(), user.path("emailVerified").asBoolean(true))));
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

	/**
	 * Name of the answer giving a restored user's password, which is never
	 * saved.
	 *
	 * @param userPool User pool, as the application names it.
	 * @param username User name.
	 * @return Name of the answer.
	 */
	public static String passwordAnswer(String userPool, String username) {
		return "password-" + userPool + "-" + username;
	}

	/**
	 * Saves each user with its groups, email, name and phone, never its password, and one
	 * signing in through another provider with the provider's name and its
	 * identifier for the person. A user pool with no users writes nothing.
	 */
	@Override
	public void save(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception {
		String userPool = userPool(settings);
		String poolId = CognitoUsersDeployment.poolId(settings, context);
		Map<String, Object> users = new TreeMap<>();
		try (CognitoIdentityProviderClient cognito = CognitoUsersDeployment.cognito(context)) {
			for (UserType user : cognito.listUsersPaginator((request) -> request.userPoolId(poolId)).users()) {
				Map<String, Object> entry = new LinkedHashMap<>();
				List<String> groups = cognito
						.adminListGroupsForUserPaginator(
								(request) -> request.userPoolId(poolId).username(user.username()))
						.groups().stream().map(GroupType::groupName).sorted().toList();
				if (!groups.isEmpty()) {
					entry.put("groups", groups);
				}
				for (AttributeType attribute : user.attributes()) {
					switch (attribute.name()) {
					case "email", "name" -> entry.put(attribute.name(), attribute.value());
					case "phone_number" -> entry.put("phone", attribute.value());
					default -> {
						// Not the person's details
					}
					}
				}
				if (entry.containsKey("email") && user.attributes().stream().noneMatch((attribute) -> "email_verified"
						.equals(attribute.name()) && "true".equals(attribute.value()))) {
					entry.put("emailVerified", false);
				}
				for (AttributeType attribute : user.attributes()) {
					if ("identities".equals(attribute.name())) {
						JsonNode identities = mapper.readTree(attribute.value());
						if (identities.isArray() && !identities.isEmpty()) {
							JsonNode identity = identities.get(0);
							entry.put("provider", Map.of("name", identity.path("providerName").asString(), "id",
									identity.path("userId").asString()));
						}
					}
				}
				users.put(user.username(), entry);
			}
		}
		if (users.isEmpty()) {
			return;
		}
		Path file = seedFile(saved, userPool);
		Files.createDirectories(file.getParent());
		Files.writeString(file, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(users) + "\n");
	}

	/**
	 * Restores each saved user, with its groups and what is known of its person. Its password is the
	 * answer {@link #passwordAnswer(String, String)}, or without one the user
	 * sets a new password. One signing in through another provider is linked to
	 * the person's identity there, so signing in there again finds them as they
	 * were.
	 */
	@Override
	public void restore(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception {
		String userPool = userPool(settings);
		Path file = seedFile(saved, userPool);
		if (!Files.isRegularFile(file)) {
			return;
		}
		List<User> users = readSaved(file);
		String poolId = CognitoUsersDeployment.poolId(settings, context);
		try (CognitoIdentityProviderClient cognito = CognitoUsersDeployment.cognito(context)) {
			for (User user : users) {
				CognitoUsersDeployment.createIfMissing(cognito, poolId, user.username());
				java.util.Optional<String> password = context.getAnswer(passwordAnswer(userPool, user.username()));
				if (password.isPresent()) {
					CognitoUsersDeployment.setPassword(cognito, poolId, user.username(), password.get());
				}
				describe(cognito, poolId, user);
				for (String group : user.groups()) {
					cognito.adminAddUserToGroup(
							(request) -> request.userPoolId(poolId).username(user.username()).groupName(group));
				}
				if (user.provider() != null) {
					cognito.adminLinkProviderForUser((request) -> request.userPoolId(poolId)
							.destinationUser((destination) -> destination.providerName("Cognito")
									.providerAttributeValue(user.username()))
							.sourceUser((source) -> source.providerName(user.provider().name())
									.providerAttributeName("Cognito_Subject")
									.providerAttributeValue(user.provider().id())));
				}
			}
		}
	}

	/**
	 * Gives the user what is known of their person.
	 */
	private static void describe(CognitoIdentityProviderClient cognito, String poolId, User user) {
		Map<String, String> known = new LinkedHashMap<>();
		if (user.email() != null) {
			known.put("email", user.email());
			known.put("email_verified", String.valueOf(user.person().isEmailVerified()));
		}
		String name = user.person().name();
		if (name != null) {
			known.put("name", name);
			int last = name.lastIndexOf(' ');
			known.put("given_name", (last < 0) ? name : name.substring(0, last).strip());
			if (last >= 0) {
				known.put("family_name", name.substring(last + 1));
			}
		}
		if (user.person().phone() != null) {
			known.put("phone_number", user.person().phone());
		}
		if (!known.isEmpty()) {
			cognito.adminUpdateUserAttributes((request) -> request.userPoolId(poolId).username(user.username())
					.userAttributes(known.entrySet().stream()
							.map((entry) -> AttributeType.builder().name(entry.getKey()).value(entry.getValue()).build())
							.toList()));
		}
	}

	private static String userPool(Map<String, Object> settings) {
		String userPool = (String) settings.get(USER_POOL_SETTING);
		if ((userPool == null) || userPool.isBlank()) {
			throw new IllegalArgumentException("Seed of users needs its " + USER_POOL_SETTING);
		}
		return userPool;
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
				describe(cognito, poolId, user);
				for (String group : user.groups()) {
					cognito.adminAddUserToGroup(
							(request) -> request.userPoolId(poolId).username(user.username()).groupName(group));
				}
			}
		}
	}

}
