package net.officefloor.cloud.authentication;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.CoordinatingManagedObject;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.ObjectRegistry;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;

/**
 * {@link ManagedObjectSource} providing {@link CognitoSessions}.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoSessionsManagedObjectSource
		extends AbstractManagedObjectSource<CognitoSessionsManagedObjectSource.Dependencies, None> {

	/**
	 * Dependency keys.
	 */
	public static enum Dependencies {
		STORE, LOGIN, SECRETS
	}

	/**
	 * Property for the name of the secret holding the key that encrypts the
	 * session tokens.
	 */
	public static final String PROPERTY_KEY_SECRET = "key.secret";

	/**
	 * Property for the name of the table holding the sessions, so a tool running
	 * the application locally can look in them, with the
	 * {@link CognitoSessionLookupType}. Not looked in when not given.
	 */
	public static final String PROPERTY_TABLE = "table";

	/**
	 * Property for the number of days a session may go unused before it ends.
	 */
	public static final String PROPERTY_IDLE_TIMEOUT_DAYS = "idle.timeout.days";

	/**
	 * Name of the secret holding the key.
	 */
	private String keySecret;

	/**
	 * Time a session may go unused before it ends.
	 */
	private Duration idleTimeout;

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties
	}

	@Override
	protected void loadMetaData(MetaDataContext<Dependencies, None> context) throws Exception {
		this.keySecret = context.getManagedObjectSourceContext().getProperty(PROPERTY_KEY_SECRET,
				SessionCipher.DEFAULT_KEY_SECRET);
		String idleDays = context.getManagedObjectSourceContext().getProperty(PROPERTY_IDLE_TIMEOUT_DAYS,
				String.valueOf(CognitoSessions.DEFAULT_IDLE_TIMEOUT.toDays()));
		long days;
		try {
			days = Long.parseLong(idleDays.trim());
		} catch (NumberFormatException ex) {
			days = 0;
		}
		if (days <= 0) {
			throw new IllegalArgumentException(
					"Property " + PROPERTY_IDLE_TIMEOUT_DAYS + " must be a whole number of days, more than 0");
		}
		this.idleTimeout = Duration.ofDays(days);

		// Declare the key for the deployment, made on first deployment (no side effects),
		// and where the sessions are, for a tool to look in them when run locally
		String table = context.getManagedObjectSourceContext().getProperty(PROPERTY_TABLE, null);
		long idleTimeoutDays = days;
		AwsDeployment.getCurrent().ifPresent((deployment) -> {
			CloudFormationTemplate template = deployment.getTemplate();
			template.requireSecret(this.keySecret, CloudFormationTemplate.SecretSource.GENERATED_KEY,
					"Key encrypting sign in sessions");
			if ((table != null) && !table.isBlank()) {
				template.sessionLookup(CognitoSessionLookupType.TYPE + "-" + table, CognitoSessionLookupType.TYPE,
						Map.of(CognitoSessionLookupType.TABLE, table, CognitoSessionLookupType.KEY_SECRET,
								this.keySecret, CognitoSessionLookupType.IDLE_TIMEOUT_DAYS, idleTimeoutDays));
			}
		});
		context.setObjectClass(CognitoSessions.class);
		context.setManagedObjectClass(CognitoSessionsManagedObject.class);
		context.addDependency(Dependencies.STORE, KeyValueStore.class);
		context.addDependency(Dependencies.LOGIN, CognitoLogin.class);
		context.addDependency(Dependencies.SECRETS, Secrets.class);
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return new CognitoSessionsManagedObject(this.keySecret, this.idleTimeout);
	}

	/**
	 * {@link ManagedObject} for the {@link CognitoSessions}.
	 */
	private static class CognitoSessionsManagedObject implements CoordinatingManagedObject<Dependencies> {

		private final String keySecret;

		private final Duration idleTimeout;

		private CognitoSessions sessions;

		private CognitoSessionsManagedObject(String keySecret, Duration idleTimeout) {
			this.keySecret = keySecret;
			this.idleTimeout = idleTimeout;
		}

		@Override
		public void loadObjects(ObjectRegistry<Dependencies> registry) throws Throwable {
			KeyValueStore store = new BusyAnswerKeyValueStore((KeyValueStore) registry.getObject(Dependencies.STORE));
			CognitoLogin login = (CognitoLogin) registry.getObject(Dependencies.LOGIN);
			Secrets secrets = (Secrets) registry.getObject(Dependencies.SECRETS);
			SessionCipher cipher = SessionCipher.fromSecrets(secrets, this.keySecret);
			this.sessions = new CognitoSessions(store, login, cipher, this.idleTimeout, Clock.systemUTC());
		}

		@Override
		public Object getObject() throws Throwable {
			return this.sessions;
		}
	}

}
