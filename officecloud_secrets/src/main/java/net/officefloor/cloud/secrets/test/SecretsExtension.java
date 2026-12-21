package net.officefloor.cloud.secrets.test;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.secrets.ParameterStoreSecrets;
import net.officefloor.cloud.secrets.SecretsConnect;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException;
import software.amazon.awssdk.services.ssm.model.ParameterType;

/**
 * <p>
 * {@link Extension} that loads secrets into AWS Emulator, and points
 * {@link SecretsManagedObjectSource} at the emulator.
 * <p>
 * Register after the emulator, so it starts first:
 *
 * <pre>
 * &#64;RegisterExtension
 * &#64;Order(1)
 * static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();
 *
 * &#64;RegisterExtension
 * &#64;Order(2)
 * static final SecretsExtension secrets = new SecretsExtension(emulator).secret("db.password", "local");
 * </pre>
 *
 * Requires <code>officecloud_awsemulator</code> as a test dependency.
 *
 * @author Daniel Sagenschneider
 */
public class SecretsExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

	/**
	 * AWS Emulator.
	 */
	private final AbstractAwsEmulatorConnectJunit emulator;

	/**
	 * Path that all secrets are under.
	 */
	private String path = SecretsManagedObjectSource.DEFAULT_PATH;

	/**
	 * Obtains the Parameter Store path the secrets are under.
	 *
	 * @return Path.
	 */
	public String getPath() {
		return this.path;
	}

	/**
	 * Secret values by name.
	 */
	private final Map<String, String> secrets = new LinkedHashMap<>();

	/**
	 * {@link SsmClient} while loaded.
	 */
	private SsmClient ssm = null;

	/**
	 * Indicates if load for each test.
	 */
	private boolean isEach = true;

	/**
	 * Instantiate.
	 *
	 * @param emulator AWS Emulator.
	 */
	public SecretsExtension(AbstractAwsEmulatorConnectJunit emulator) {
		this.emulator = emulator;
	}

	/**
	 * Specifies the path that all secrets are under. Must match the
	 * {@link SecretsManagedObjectSource#PROPERTY_PATH} property.
	 *
	 * @param path Path.
	 * @return <code>this</code>.
	 */
	public SecretsExtension path(String path) {
		this.path = path;
		return this;
	}

	/**
	 * Adds a secret to load.
	 *
	 * @param name  Name of the secret.
	 * @param value Value of the secret.
	 * @return <code>this</code>.
	 */
	public SecretsExtension secret(String name, String value) {
		this.secrets.put(name, value);
		return this;
	}

	/**
	 * Puts a secret into the emulator while loaded, such as one created by
	 * another extension. It is removed with the others.
	 *
	 * @param name  Name of the secret.
	 * @param value Value of the secret.
	 */
	public void putSecret(String name, String value) {
		String parameterName = ParameterStoreSecrets.getParameterName(this.getParameterPath(), name);
		this.getSsmClient().putParameter((request) -> request.name(parameterName).value(value)
				.type(ParameterType.SECURE_STRING).overwrite(true));
		this.secrets.put(name, value);
	}

	/**
	 * Obtains the {@link SsmClient} connected to the emulator. Only available
	 * while loaded.
	 *
	 * @return {@link SsmClient}.
	 */
	/**
	 * Obtains the path the secrets are written under, with the tests'
	 * application named.
	 *
	 * @return Path, ending with <code>/</code>.
	 */
	public String getParameterPath() {
		return net.officefloor.cloud.cloudformation.CloudFormationTemplate.secretsPath(this.path,
				this.emulator.getApplication());
	}

	public SsmClient getSsmClient() {
		if (this.ssm == null) {
			throw new IllegalStateException("Secrets not loaded");
		}
		return this.ssm;
	}

	/**
	 * Loads the secrets into the emulator.
	 */
	protected void load() {

		// Avoid loading if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		// Load the secrets
		this.ssm = this.emulator.client(SsmClient.builder());
		for (Map.Entry<String, String> secret : this.secrets.entrySet()) {
			String parameterName = ParameterStoreSecrets.getParameterName(this.getParameterPath(), secret.getKey());
			this.ssm.putParameter((request) -> request.name(parameterName).value(secret.getValue())
					.type(ParameterType.SECURE_STRING).overwrite(true));
		}

		// Connect secrets to the emulator, under the tests' application
		SecretsConnect.setSsmClientFactory(() -> this.emulator.client(SsmClient.builder()));
		SecretsConnect.setPath(this.getParameterPath());
	}

	/**
	 * Removes the secrets from the emulator.
	 */
	protected void unload() {

		// Avoid unloading if emulator skipped
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		try {
			if (this.ssm != null) {
				for (String name : this.secrets.keySet()) {
					String parameterName = ParameterStoreSecrets.getParameterName(this.getParameterPath(), name);
					try {
						this.ssm.deleteParameter((request) -> request.name(parameterName));
					} catch (ParameterNotFoundException ex) {
						// Already removed by the test
					}
				}
				this.ssm.close();
			}
		} finally {
			this.ssm = null;
			SecretsConnect.setSsmClientFactory(null);
			SecretsConnect.setPath(null);
		}
	}

	/*
	 * ================== Extension ===================
	 */

	@Override
	public void beforeAll(ExtensionContext context) throws Exception {
		this.load();
		this.isEach = false;
	}

	@Override
	public void beforeEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.load();
		}
	}

	@Override
	public void afterEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.unload();
		}
	}

	@Override
	public void afterAll(ExtensionContext context) throws Exception {
		if (!this.isEach) {
			this.unload();
		}
	}

}
