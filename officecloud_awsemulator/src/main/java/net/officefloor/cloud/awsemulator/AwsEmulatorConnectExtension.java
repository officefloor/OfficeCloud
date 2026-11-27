package net.officefloor.cloud.awsemulator;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * <p>
 * {@link Extension} that connects to an AWS Emulator already running, such as
 * the Linux package started in CI. It does not start or stop the emulator, so
 * state carries over between tests.
 *
 * <pre>
 * &#64;RegisterExtension
 * static final AwsEmulatorConnectExtension emulator = new AwsEmulatorConnectExtension();
 * </pre>
 *
 * @author Daniel Sagenschneider
 */
public class AwsEmulatorConnectExtension extends AbstractAwsEmulatorConnectJunit
		implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

	/**
	 * Indicates if connect for each test.
	 */
	private boolean isEach = true;

	/**
	 * Instantiate with default {@link Configuration}.
	 */
	public AwsEmulatorConnectExtension() {
		super();
	}

	/**
	 * Instantiate.
	 *
	 * @param configuration {@link Configuration}.
	 */
	public AwsEmulatorConnectExtension(Configuration configuration) {
		super(configuration);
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
