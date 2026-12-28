package net.officefloor.cloud.cognito.test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLContext;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.LocalStandInType;
import net.officefloor.cloud.cognito.CognitoHostedLogin;
import net.officefloor.cloud.cognito.CognitoLoginManagedObjectSource;
import net.officefloor.cloud.cognito.CognitoUserPoolDeployment;
import net.officefloor.cloud.cognito.LoginFailedException;
import net.officefloor.cloud.cognito.LoginTokens;
import net.officefloor.cloud.cognito.UsersSeedType;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ExplicitAuthFlowsType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserPoolClientType;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Stands in, while the application runs locally on AWS Emulator, for
 * Cognito's hosted sign in and each third party provider, such as Google. So
 * running locally never goes to Google: signing in with it shows a
 * {@link LocalSignInPage} of the seed users, and choosing one signs in as that
 * user.
 * <p>
 * The page and the token endpoint are served on the application's own origin,
 * under {@link #PATH}, and the application is told to use them in place of
 * Cognito's domain, with {@link CognitoLoginManagedObjectSource#LOCAL_SIGN_IN_VARIABLE}.
 * Both are in the one process, so the codes the page issues are the ones the
 * token endpoint takes.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLocalSignIn implements LocalStandInType {

	/**
	 * Type of the stand in.
	 */
	public static final String TYPE = "cognito-sign-in";

	/**
	 * Path served, on the application's origin.
	 */
	public static final String PATH = "/.local/signin/";

	/**
	 * Setting naming the user pool.
	 */
	public static final String USER_POOL = "UserPool";

	/**
	 * Setting giving the callback address, or its path on the origin.
	 */
	public static final String CALLBACK_URL = "CallbackUrl";

	/**
	 * Setting listing the providers, each with its <code>Name</code> in the user
	 * pool, <code>Id</code> and <code>Label</code>.
	 */
	public static final String PROVIDERS = "Providers";

	/**
	 * What each of {@link #PROVIDERS} gives of a person, as the user pool names
	 * it, such as <code>email</code>.
	 */
	public static final String ATTRIBUTES = "Attributes";

	/**
	 * Setting giving the role of an administrator, the first of whom the page
	 * has chosen to start with.
	 */
	public static final String ADMIN_ROLE = "AdminRole";

	/**
	 * Path, on the application's origin, where a seed user is signed in by their
	 * name and password, for a tool attacking the application as that user.
	 */
	public static final String SEED_PATH = PATH + "seed";

	/**
	 * Cookie carrying a seed user, signed in by {@link #SEED_PATH}, through the
	 * application's own sign in to the stand in.
	 */
	static final String SEED_COOKIE = "officecloud_local_seed";

	/**
	 * How long a seed user's sign in may take to reach the stand in.
	 */
	private static final java.time.Duration SEED_DURATION = java.time.Duration.ofMinutes(1);

	/**
	 * Largest form accepted.
	 */
	private static final int MAX_FORM_BYTES = 16 * 1024;

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Obtains the address standing in for Cognito's domain.
	 *
	 * @param origin The application's local origin.
	 * @return Address, such as <code>https://localhost:8443/.local/signin</code>.
	 */
	public static String domainUrl(String origin) {
		return origin + PATH.substring(0, PATH.length() - 1);
	}

	@Override
	public String getType() {
		return TYPE;
	}

	@Override
	@SuppressWarnings("unchecked")
	public Started start(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception {
		String origin = context.getSetting(FrontDoor.ORIGIN_SETTING);
		String userPool = (String) settings.get(USER_POOL);
		String clientId = context.getSetting(CognitoUserPoolDeployment.clientIdSetting(userPool));
		String callback = (String) settings.get(CALLBACK_URL);
		if (callback.startsWith("/")) {
			callback = origin + callback;
		}

		// The providers, each naming itself on the page
		Map<String, String> providerIds = new HashMap<>();
		Map<String, String> labels = new HashMap<>();
		Map<String, List<String>> attributes = new HashMap<>();
		for (Object item : (List<Object>) settings.getOrDefault(PROVIDERS, List.of())) {
			Map<String, Object> provider = (Map<String, Object>) item;
			providerIds.put((String) provider.get("Name"), (String) provider.get("Id"));
			labels.put((String) provider.get("Name"), (String) provider.get("Label"));
			attributes.put((String) provider.get("Name"),
					(List<String>) provider.getOrDefault(ATTRIBUTES, List.of("email", "name")));
		}

		// The seed users, signed in as by their password, which never leaves here
		Map<String, List<String>> offered = new LinkedHashMap<>();
		Map<String, String> passwords = new HashMap<>();
		Path users = (seed == null) ? null : UsersSeedType.seedFile(seed, userPool);
		if ((users != null) && Files.isRegularFile(users)) {
			for (UsersSeedType.User user : UsersSeedType.read(users)) {
				offered.put(user.username(), user.groups());
				passwords.put(user.username(), user.password());
			}
		}

		// Signing in, against the user pool on the emulator
		CognitoIdentityProviderClient client = context
				.configure(CognitoIdentityProviderClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()))
				.build();
		String domainUrl = domainUrl(origin);
		String userPoolId = context.getSetting(CognitoUserPoolDeployment.userPoolIdSetting(userPool));
		allowPasswordFlow(client, userPoolId, clientId);
		LocalHostedLogin login = new LocalHostedLogin(domainUrl + "/oauth2/authorize",
				new CognitoHostedLogin.Details(domainUrl, clientId, callback, SSLContext.getDefault()), providerIds,
				client, (username) -> password(client, userPoolId, username, passwords));
		LocalSignInPage page = new LocalSignInPage(
				(authorizeUrl, username) -> login.signInAt(authorizeUrl,
						signedInAs(client, userPoolId, authorizeUrl, username, passwords, attributes)),
				login.getAuthorizeEndpoint(), offered, (String) settings.getOrDefault(ADMIN_ROLE,
						CognitoLoginManagedObjectSource.DEFAULT_ADMIN_ROLE),
				labels);
		Seeding seeding = new Seeding(signInPath(callback, providerIds.values()), List.copyOf(offered.keySet()), passwords);
		HttpHandler handler = (exchange) -> {
			String path = exchange.getRequestURI().getPath();
			if ((PATH + "oauth2/authorize").equals(path)) {
				String seeded = "GET".equals(exchange.getRequestMethod()) ? seeding.take(exchange) : null;
				if (seeded == null) {
					page.handle(exchange);
				} else {
					seeded(exchange, login, seeded, (authorizeUrl) -> login.signInAt(authorizeUrl,
							signedInAs(client, userPoolId, authorizeUrl, seeded, passwords, attributes)));
				}
			} else if (SEED_PATH.equals(path)) {
				seeding.seed(exchange);
			} else if ((PATH + "oauth2/token").equals(path)) {
				token(exchange, login);
			} else {
				LocalSignInPage.send(exchange, 404, "text/plain", "Not found");
			}
		};
		Map<String, String> environment = Map.of(CognitoLoginManagedObjectSource.LOCAL_SIGN_IN_VARIABLE, domainUrl);
		return new Started() {

			@Override
			public Map<String, HttpHandler> getRoutes() {
				return Map.of(PATH, handler);
			}

			@Override
			public Map<String, String> getEnvironment() {
				return environment;
			}

			@Override
			public void close() {
				client.close();
			}
		};
	}

	/**
	 * Obtains the path on the application's origin that starts signing in
	 * through the first provider. It is beside the callback, as
	 * {@link net.officefloor.cloud.cognito.CognitoHttpSecurity#addLoginEndpoints}
	 * adds <code>login/{provider}</code> and <code>callback</code> under the one
	 * path.
	 *
	 * @param callback  Callback address.
	 * @param providers Identifier of each provider.
	 * @return Path, or <code>null</code> when there is no provider.
	 */
	static String signInPath(String callback, java.util.Collection<String> providers) {
		if (providers.isEmpty()) {
			return null;
		}
		String path = java.net.URI.create(callback).getPath();
		return path.substring(0, path.lastIndexOf('/') + 1) + "login/" + providers.iterator().next();
	}

	/**
	 * Seed users signed in by their name and password, each sent on through the
	 * application's own sign in to the stand in, carrying a cookie used once.
	 */
	private static class Seeding {

		private final String signInPath;

		private final List<String> usernames;

		private final Map<String, String> passwords;

		private final Map<String, Seeded> seeded = new java.util.concurrent.ConcurrentHashMap<>();

		private final java.security.SecureRandom random = new java.security.SecureRandom();

		private record Seeded(String username, java.time.Instant until) {
		}

		private Seeding(String signInPath, List<String> usernames, Map<String, String> passwords) {
			this.signInPath = signInPath;
			this.usernames = List.copyOf(usernames);
			this.passwords = passwords;
		}

		/**
		 * <code>POST</code> of the seed user's <code>username</code> and
		 * <code>password</code>, as JSON. Once checked, sends on to the
		 * application's sign in.
		 */
		private void seed(HttpExchange exchange) throws java.io.IOException {
			try {
				if (!"POST".equals(exchange.getRequestMethod())) {
					LocalSignInPage.send(exchange, 405, "text/plain", "Method not allowed");
					return;
				}
				byte[] body;
				try (java.io.InputStream input = exchange.getRequestBody()) {
					body = input.readNBytes(MAX_FORM_BYTES + 1);
				}
				String username = null;
				String password = null;
				if (body.length <= MAX_FORM_BYTES) {
					try {
						tools.jackson.databind.JsonNode sent = mapper.readTree(body);
						username = sent.path("username").asString(null);
						password = sent.path("password").asString(null);
					} catch (RuntimeException ex) {
						// Not JSON, so not signed in
					}
				}
				String expected = (username == null) ? null : this.passwords.get(username);
				if ((this.signInPath == null) || (password == null) || (expected == null)
						|| !this.usernames.contains(username) || !java.security.MessageDigest.isEqual(
								expected.getBytes(StandardCharsets.UTF_8), password.getBytes(StandardCharsets.UTF_8))) {
					LocalSignInPage.send(exchange, 401, "application/json", "{\"error\":\"Not a seed user\"}");
					return;
				}

				// Sent on through the application, to return to the stand in
				this.seeded.values().removeIf((seeded) -> seeded.until().isBefore(java.time.Instant.now()));
				byte[] bytes = new byte[32];
				this.random.nextBytes(bytes);
				String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
				this.seeded.put(token, new Seeded(username, java.time.Instant.now().plus(SEED_DURATION)));
				exchange.getResponseHeaders().add("Set-Cookie", SEED_COOKIE + "=" + token + "; Path=" + PATH
						+ "; Max-Age=" + SEED_DURATION.getSeconds() + "; HttpOnly; Secure; SameSite=Strict");
				exchange.getResponseHeaders().set("Location", this.signInPath);
				exchange.getResponseHeaders().set("Cache-Control", "no-store");
				exchange.sendResponseHeaders(303, -1);
			} finally {
				exchange.close();
			}
		}

		/**
		 * Takes the seed user a request to the stand in carries, used once.
		 *
		 * @return Seed user, or <code>null</code> when none.
		 */
		private String take(HttpExchange exchange) {
			for (String header : exchange.getRequestHeaders().getOrDefault("Cookie", List.of())) {
				for (String cookie : header.split(";")) {
					String[] pair = cookie.strip().split("=", 2);
					if ((pair.length == 2) && SEED_COOKIE.equals(pair[0])) {
						Seeded seeded = this.seeded.remove(pair[1]);
						if ((seeded != null) && seeded.until().isAfter(java.time.Instant.now())) {
							return seeded.username();
						}
					}
				}
			}
			return null;
		}
	}

	/**
	 * Signs in the seed user at the stand in, returning to the application, as
	 * choosing them on the page does.
	 */
	private static void seeded(HttpExchange exchange, LocalHostedLogin login, String username,
			java.util.function.UnaryOperator<String> signIn) throws java.io.IOException {
		try {
			String query = exchange.getRequestURI().getRawQuery();
			String returnTo = signIn.apply(login.getAuthorizeEndpoint() + "?" + ((query == null) ? "" : query));
			exchange.getResponseHeaders().add("Set-Cookie",
					SEED_COOKIE + "=; Path=" + PATH + "; Max-Age=0; HttpOnly; Secure; SameSite=Strict");
			exchange.getResponseHeaders().set("Location", returnTo);
			exchange.getResponseHeaders().set("Cache-Control", "no-store");
			exchange.sendResponseHeaders(303, -1);
		} catch (IllegalArgumentException ex) {
			LocalSignInPage.send(exchange, 400, "text/plain", "Not a valid sign in");
		} finally {
			exchange.close();
		}
	}

	/**
	 * Lets the stand in obtain a user's tokens with their password, on the user
	 * pool of the emulator only, as {@link StandInSignIn} does for tests. An
	 * application signing in only through providers has no password sign in, so
	 * its app client otherwise refuses the stand in. What is deployed to AWS is
	 * never changed, as this runs only locally. Every other setting of the app
	 * client is kept.
	 *
	 * @param client     Cognito, of the emulator.
	 * @param userPoolId User pool.
	 * @param clientId   App client.
	 */
	public static void allowPasswordFlow(CognitoIdentityProviderClient client, String userPoolId, String clientId) {
		UserPoolClientType app = client
				.describeUserPoolClient((request) -> request.userPoolId(userPoolId).clientId(clientId))
				.userPoolClient();
		if (app.explicitAuthFlows().contains(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH)) {
			return;
		}
		List<ExplicitAuthFlowsType> flows = new ArrayList<>(app.explicitAuthFlows());
		flows.add(ExplicitAuthFlowsType.ALLOW_USER_PASSWORD_AUTH);
		client.updateUserPoolClient((request) -> request.userPoolId(userPoolId).clientId(clientId)
				.clientName(app.clientName()).explicitAuthFlows(flows)
				.refreshTokenValidity(app.refreshTokenValidity()).accessTokenValidity(app.accessTokenValidity())
				.idTokenValidity(app.idTokenValidity()).tokenValidityUnits(app.tokenValidityUnits())
				.readAttributes(app.readAttributes()).writeAttributes(app.writeAttributes())
				.supportedIdentityProviders(app.supportedIdentityProviders()).callbackURLs(app.callbackURLs())
				.logoutURLs(app.logoutURLs()).defaultRedirectURI(app.defaultRedirectURI())
				.allowedOAuthFlows(app.allowedOAuthFlows()).allowedOAuthScopes(app.allowedOAuthScopes())
				.allowedOAuthFlowsUserPoolClient(app.allowedOAuthFlowsUserPoolClient())
				.preventUserExistenceErrors(app.preventUserExistenceErrors())
				.enableTokenRevocation(app.enableTokenRevocation())
				.enablePropagateAdditionalUserContextData(app.enablePropagateAdditionalUserContextData())
				.authSessionValidity(app.authSessionValidity()));
	}

	/**
	 * Obtains the password to sign in as a test user.
	 */
	private static synchronized String password(CognitoIdentityProviderClient client, String userPoolId,
			String username, Map<String, String> passwords) {
		return passwords.get(username);
	}

	/**
	 * Obtains the user signed in as. A seed user in the user pool is signed in as
	 * itself. Otherwise, as Cognito makes a user the first time someone signs in
	 * through a provider, the user is made, named by the provider as Cognito
	 * names it, such as <code>Google_alice</code>, with a password of its own.
	 * So an application served as deployed, with no seed data, signs people in
	 * too.
	 * <p>
	 * Either has what the provider gives of a person, such as their email and
	 * name, made up when the seed data does not say.
	 */
	private static synchronized String signedInAs(CognitoIdentityProviderClient client, String userPoolId,
			String authorizeUrl, String username, Map<String, String> passwords,
			Map<String, List<String>> attributes) {
		String provider = LocalHostedLogin.queryParameters(authorizeUrl).get("identity_provider");
		List<String> given = attributes.getOrDefault(provider, List.of());
		if (exists(client, userPoolId, username)) {
			describe(client, userPoolId, username, username, given);
			return username;
		}
		String federated = provider + "_" + username;
		if (!passwords.containsKey(federated)) {
			// Made by an earlier run when there already, its password forgotten
			if (!exists(client, userPoolId, federated)) {
				client.adminCreateUser((request) -> request.userPoolId(userPoolId).username(federated).messageAction(
						software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType.SUPPRESS));
			}
			givePassword(client, userPoolId, federated, passwords);
		}
		describe(client, userPoolId, federated, username, given);
		return federated;
	}

	/**
	 * Makes up what the provider gives of a person that the user has not.
	 */
	private static void describe(CognitoIdentityProviderClient client, String userPoolId, String user, String person,
			List<String> given) {
		java.util.Set<String> has = new java.util.HashSet<>();
		client.adminGetUser((request) -> request.userPoolId(userPoolId).username(user)).userAttributes()
				.forEach((attribute) -> has.add(attribute.name()));
		String first = person.contains("@") ? person.substring(0, person.indexOf('@')) : person;
		first = first.substring(0, 1).toUpperCase() + first.substring(1);
		Map<String, String> madeUp = Map.of("email", person.contains("@") ? person : person + "@example.com", "name",
				first + " Example", "given_name", first, "family_name", "Example");
		List<software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType> missing = new ArrayList<>();
		for (String name : given) {
			if (madeUp.containsKey(name) && !has.contains(name)) {
				missing.add(software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType.builder()
						.name(name).value(madeUp.get(name)).build());
			}
		}
		if (!missing.isEmpty()) {
			client.adminUpdateUserAttributes(
					(request) -> request.userPoolId(userPoolId).username(user).userAttributes(missing));
		}
	}

	private static boolean exists(CognitoIdentityProviderClient client, String userPoolId, String username) {
		try {
			client.adminGetUser((request) -> request.userPoolId(userPoolId).username(username));
			return true;
		} catch (software.amazon.awssdk.services.cognitoidentityprovider.model.UserNotFoundException ex) {
			return false;
		}
	}

	/**
	 * Gives a user a password of its own, which never leaves here.
	 */
	private static void givePassword(CognitoIdentityProviderClient client, String userPoolId, String username,
			Map<String, String> passwords) {
		byte[] random = new byte[24];
		new java.security.SecureRandom().nextBytes(random);
		String password = "Aa1!" + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
		client.adminSetUserPassword(
				(request) -> request.userPoolId(userPoolId).username(username).password(password).permanent(true));
		passwords.put(username, password);
	}

	/**
	 * Exchanges a code the page issued for the user's tokens, as Cognito's
	 * <code>/oauth2/token</code> does.
	 */
	private static void token(HttpExchange exchange, LocalHostedLogin login) throws java.io.IOException {
		if (!"POST".equals(exchange.getRequestMethod())) {
			LocalSignInPage.send(exchange, 405, "text/plain", "Method not allowed");
			return;
		}
		try {
			Map<String, String> form = LocalSignInPage.readForm(exchange);
			if (!"authorization_code".equals(form.get("grant_type"))) {
				LocalSignInPage.send(exchange, 400, "application/json", "{\"error\":\"unsupported_grant_type\"}");
				return;
			}

			// Client authenticates with its secret, as HTTP basic (RFC 6749 2.3.1)
			String authorization = exchange.getRequestHeaders().getFirst("Authorization");
			if ((authorization == null) || !authorization.startsWith("Basic ")) {
				LocalSignInPage.send(exchange, 401, "application/json", "{\"error\":\"invalid_client\"}");
				return;
			}
			String basic = new String(Base64.getDecoder().decode(authorization.substring("Basic ".length()).trim()),
					StandardCharsets.UTF_8);
			int colon = basic.indexOf(':');
			if (colon < 0) {
				LocalSignInPage.send(exchange, 401, "application/json", "{\"error\":\"invalid_client\"}");
				return;
			}
			String clientSecret = URLDecoder.decode(basic.substring(colon + 1), StandardCharsets.UTF_8);

			// Tokens of the user the code was issued for
			LoginTokens tokens = login.exchange(form.get("code"), form.get("code_verifier"), clientSecret);
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("access_token", tokens.getAccessToken());
			body.put("id_token", tokens.getIdToken());
			body.put("refresh_token", tokens.getRefreshToken());
			body.put("expires_in", tokens.getExpiresInSeconds());
			body.put("token_type", "Bearer");
			LocalSignInPage.send(exchange, 200, "application/json", mapper.writeValueAsString(body));
		} catch (LoginFailedException | IllegalArgumentException ex) {
			LocalSignInPage.send(exchange, 400, "application/json", "{\"error\":\"invalid_grant\"}");
		} catch (RuntimeException ex) {
			LocalSignInPage.send(exchange, 500, "application/json", "{\"error\":\"server_error\"}");
		}
	}

}
