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
		for (Object item : (List<Object>) settings.getOrDefault(PROVIDERS, List.of())) {
			Map<String, Object> provider = (Map<String, Object>) item;
			providerIds.put((String) provider.get("Name"), (String) provider.get("Id"));
			labels.put((String) provider.get("Name"), (String) provider.get("Label"));
		}

		// The seed users, signed in as by their password, which never leaves here
		List<String> usernames = new ArrayList<>();
		Map<String, String> passwords = new HashMap<>();
		Path users = (seed == null) ? null : UsersSeedType.seedFile(seed, userPool);
		if ((users != null) && Files.isRegularFile(users)) {
			for (UsersSeedType.User user : UsersSeedType.read(users)) {
				usernames.add(user.username());
				passwords.put(user.username(), user.password());
			}
		}

		// Signing in, against the user pool on the emulator
		CognitoIdentityProviderClient client = context
				.configure(CognitoIdentityProviderClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()))
				.build();
		String domainUrl = domainUrl(origin);
		LocalHostedLogin login = new LocalHostedLogin(domainUrl + "/oauth2/authorize",
				new CognitoHostedLogin.Details(domainUrl, clientId, callback, SSLContext.getDefault()), providerIds,
				client, passwords::get);
		LocalSignInPage page = new LocalSignInPage(login::signInAt, login.getAuthorizeEndpoint(), usernames, labels);
		HttpHandler handler = (exchange) -> {
			String path = exchange.getRequestURI().getPath();
			if ((PATH + "oauth2/authorize").equals(path)) {
				page.handle(exchange);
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
