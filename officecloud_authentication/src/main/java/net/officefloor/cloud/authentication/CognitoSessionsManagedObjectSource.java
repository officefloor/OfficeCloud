package net.officefloor.cloud.authentication;

import java.time.Clock;

import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.CoordinatingManagedObject;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.ObjectRegistry;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;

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
	 * Name of the secret holding the key.
	 */
	private String keySecret;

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
		context.setObjectClass(CognitoSessions.class);
		context.setManagedObjectClass(CognitoSessionsManagedObject.class);
		context.addDependency(Dependencies.STORE, KeyValueStore.class);
		context.addDependency(Dependencies.LOGIN, CognitoLogin.class);
		context.addDependency(Dependencies.SECRETS, Secrets.class);
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return new CognitoSessionsManagedObject(this.keySecret);
	}

	/**
	 * {@link ManagedObject} for the {@link CognitoSessions}.
	 */
	private static class CognitoSessionsManagedObject implements CoordinatingManagedObject<Dependencies> {

		private final String keySecret;

		private CognitoSessions sessions;

		private CognitoSessionsManagedObject(String keySecret) {
			this.keySecret = keySecret;
		}

		@Override
		public void loadObjects(ObjectRegistry<Dependencies> registry) throws Throwable {
			KeyValueStore store = (KeyValueStore) registry.getObject(Dependencies.STORE);
			CognitoLogin login = (CognitoLogin) registry.getObject(Dependencies.LOGIN);
			Secrets secrets = (Secrets) registry.getObject(Dependencies.SECRETS);
			SessionCipher cipher = SessionCipher.fromSecrets(secrets, this.keySecret);
			this.sessions = new CognitoSessions(store, login, cipher, Clock.systemUTC());
		}

		@Override
		public Object getObject() throws Throwable {
			return this.sessions;
		}
	}

}
