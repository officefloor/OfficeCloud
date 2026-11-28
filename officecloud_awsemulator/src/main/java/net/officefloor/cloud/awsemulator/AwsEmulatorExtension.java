package net.officefloor.cloud.awsemulator;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * <p>
 * {@link Extension} that runs AWS Emulator in Docker.
 * <p>
 * Registered on a static field, one emulator serves every test in the class.
 * Registered on an instance field, each test gets a fresh emulator with empty
 * state.
 *
 * <pre>
 * &#64;RegisterExtension
 * static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();
 * </pre>
 *
 * @author Daniel Sagenschneider
 */
public class AwsEmulatorExtension extends AbstractAwsEmulatorJunit
		implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

	/**
	 * Indicates if run the emulator for each test.
	 */
	private boolean isEach = true;

	/**
	 * Instantiate with default {@link Configuration}.
	 */
	public AwsEmulatorExtension() {
		super();
	}

	/**
	 * Instantiate.
	 *
	 * @param configuration {@link Configuration}.
	 */
	public AwsEmulatorExtension(Configuration configuration) {
		super(configuration);
	}

	@Override
	public AwsEmulatorExtension provideSecret(String name, String value) {
		super.provideSecret(name, value);
		return this;
	}

	@Override
	public AwsEmulatorExtension adjust(String type, java.util.function.Consumer<java.util.Map<String, Object>> change) {
		super.adjust(type, change);
		return this;
	}

	/*
	 * ================== Extension ===================
	 */

	@Override
	public void beforeAll(ExtensionContext context) throws Exception {
		this.startAwsEmulator();
		this.isEach = false;
	}

	@Override
	public void beforeEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.startAwsEmulator();
		}
	}

	@Override
	public void afterEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.stopAwsEmulator();
		}
	}

	@Override
	public void afterAll(ExtensionContext context) throws Exception {
		if (!this.isEach) {
			this.stopAwsEmulator();
		}
	}

}
