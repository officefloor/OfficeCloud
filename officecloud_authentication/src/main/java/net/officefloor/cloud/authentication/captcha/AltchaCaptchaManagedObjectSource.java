package net.officefloor.cloud.authentication.captcha;

import java.time.Clock;
import java.time.Duration;

import net.officefloor.cloud.secrets.Secrets;
import net.officefloor.cloud.authentication.BusyAnswerKeyValueStore;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.CoordinatingManagedObject;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.ObjectRegistry;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSourceContext;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;

/**
 * {@link ManagedObjectSource} providing the {@link Captcha} as an
 * {@link AltchaCaptcha}.
 *
 * @author Daniel Sagenschneider
 */
public class AltchaCaptchaManagedObjectSource
		extends AbstractManagedObjectSource<AltchaCaptchaManagedObjectSource.Dependencies, None> {

	/**
	 * Dependencies.
	 */
	public static enum Dependencies {
		SECRETS, STORE
	}

	/**
	 * Property for the name of the secret holding the key.
	 */
	public static final String PROPERTY_KEY_SECRET = "key.secret";

	/**
	 * Property for the largest number to find.
	 */
	public static final String PROPERTY_MAX_NUMBER = "max.number";

	private String keySecretName;

	private int maxNumber;

	/*
	 * ================== ManagedObjectSource =====================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No required properties
	}

	@Override
	protected void loadMetaData(MetaDataContext<Dependencies, None> context) throws Exception {
		ManagedObjectSourceContext<None> mosContext = context.getManagedObjectSourceContext();
		this.keySecretName = mosContext.getProperty(PROPERTY_KEY_SECRET, AltchaCaptcha.DEFAULT_KEY_SECRET);
		AwsDeployment.getCurrent().ifPresent((deployment) -> deployment.getTemplate().requireSecret(
				this.keySecretName, CloudFormationTemplate.SecretSource.GENERATED_KEY, "Key signing CAPTCHA challenges"));
		this.maxNumber = Integer.parseInt(
				mosContext.getProperty(PROPERTY_MAX_NUMBER, String.valueOf(AltchaCaptcha.DEFAULT_MAX_NUMBER)));
		if (this.maxNumber < 1000) {
			throw new IllegalArgumentException(PROPERTY_MAX_NUMBER + " must be at least 1000");
		}
		context.setObjectClass(Captcha.class);
		context.setManagedObjectClass(AltchaCaptchaManagedObject.class);
		context.addDependency(Dependencies.SECRETS, Secrets.class);
		context.addDependency(Dependencies.STORE, KeyValueStore.class);
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return new AltchaCaptchaManagedObject();
	}

	/**
	 * {@link ManagedObject} for the {@link AltchaCaptcha}.
	 */
	private class AltchaCaptchaManagedObject implements CoordinatingManagedObject<Dependencies> {

		private Captcha captcha;

		@Override
		public void loadObjects(ObjectRegistry<Dependencies> registry) throws Throwable {
			Secrets secrets = (Secrets) registry.getObject(Dependencies.SECRETS);
			KeyValueStore store = new BusyAnswerKeyValueStore((KeyValueStore) registry.getObject(Dependencies.STORE));
			AltchaCaptchaManagedObjectSource source = AltchaCaptchaManagedObjectSource.this;
			this.captcha = new AltchaCaptcha(secrets, source.keySecretName, store, source.maxNumber,
					AltchaCaptcha.DEFAULT_EXPIRY, Clock.systemUTC());
		}

		@Override
		public Object getObject() throws Throwable {
			return this.captcha;
		}
	}

}
