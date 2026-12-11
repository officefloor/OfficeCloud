package net.officefloor.cloud.authentication;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.SessionLookupType;
import net.officefloor.cloud.dynamodb.DynamoDbKeyValueStore;
import net.officefloor.cloud.secrets.Secret;
import net.officefloor.cloud.secrets.SecretNotFoundException;
import net.officefloor.cloud.secrets.Secrets;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * <p>
 * Looks up who a request is signed in as, from its session cookie, when the
 * application runs locally, so a tool can record who made each request.
 * <p>
 * Reads the sessions as {@link CognitoSessions} does, from their table and with
 * their key, through {@link CognitoSessions#read(String)}, so looking never
 * changes a session.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoSessionLookupType implements SessionLookupType {

	/**
	 * Type of the sessions.
	 */
	public static final String TYPE = "cognito-sessions";

	/**
	 * Setting naming the table holding the sessions.
	 */
	public static final String TABLE = "table";

	/**
	 * Setting naming the secret holding the key encrypting the sessions.
	 */
	public static final String KEY_SECRET = "keySecret";

	/**
	 * Setting of the number of days a session may go unused before it ends.
	 */
	public static final String IDLE_TIMEOUT_DAYS = "idleTimeoutDays";

	/*
	 * =================== SessionLookupType =====================
	 */

	@Override
	public String getType() {
		return TYPE;
	}

	@Override
	public Sessions open(Map<String, Object> settings, AfterDeploymentContext context) throws Exception {
		String table = (String) settings.get(TABLE);
		String keySecret = (String) settings.getOrDefault(KEY_SECRET, SessionCipher.DEFAULT_KEY_SECRET);
		Object days = settings.get(IDLE_TIMEOUT_DAYS);
		Duration idleTimeout = (days instanceof Number) ? Duration.ofDays(((Number) days).longValue())
				: CognitoSessions.DEFAULT_IDLE_TIMEOUT;
		if ((table == null) || table.isBlank()) {
			throw new IllegalArgumentException("Sessions of type " + TYPE + " need their table");
		}

		// The key, as the application reads it
		Secrets secrets = (name) -> {
			try {
				return new Secret(name, context.readSecret(name));
			} catch (RuntimeException ex) {
				throw new SecretNotFoundException(name);
			}
		};
		SessionCipher cipher = SessionCipher.fromSecrets(secrets, keySecret);

		// The sessions, only read
		DynamoDbClient client = context.configure(DynamoDbClient.builder()).build();
		CognitoSessions sessions = new CognitoSessions(
				new DynamoDbKeyValueStore(client, DynamoDbKeyValueStore.tableName(table, context), Clock.systemUTC()),
				null, cipher, idleTimeout, Clock.systemUTC());
		return new Sessions() {

			@Override
			public Optional<SignedIn> signedIn(Map<String, String> cookies) {
				String sessionToken = cookies.get(CognitoSessions.SESSION_COOKIE);
				if (sessionToken == null) {
					return Optional.empty();
				}
				return sessions.read(sessionToken)
						.map((user) -> new SignedIn(user.getClaims().getUsername(), user.getGroups()));
			}

			@Override
			public void close() {
				client.close();
			}
		};
	}

}
