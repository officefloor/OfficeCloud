package net.officefloor.cloud.ses.test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.Extension;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.ses.EmailSenderManagedObjectSource;
import net.officefloor.cloud.ses.SesEmailDeployment;
import net.officefloor.compile.properties.PropertyConfigurable;
import software.amazon.awssdk.services.route53.Route53Client;
import software.amazon.awssdk.services.route53.model.ResourceRecordSet;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.ses.SesClient;
import software.amazon.awssdk.services.ses.model.ReceiptAction;
import software.amazon.awssdk.services.ses.model.ReceiptRule;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/**
 * <p>
 * {@link Extension} that sets up SES in AWS Emulator, and points the
 * {@link net.officefloor.cloud.email.EmailSender} at it.
 * <p>
 * The domain is verified as on AWS: its Easy DKIM records are published in the
 * emulator's Route 53. Email sent to any address at the domain is received and
 * saved to S3, so a test reads it back with {@link #inbox(String)}. The account
 * stays in the SES sandbox, so, as on AWS, only addresses at the verified
 * domain, and SES's mailbox simulator, can be sent to.
 * <p>
 * SES itself is set up from the same description the application's compile
 * gives, {@link SesEmailDeployment}, deployed through the emulator's
 * CloudFormation, with the domain in the emulator's Route 53.
 *
 * <pre>
 * &#64;RegisterExtension
 * &#64;Order(1)
 * static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();
 *
 * &#64;RegisterExtension
 * &#64;Order(2)
 * static final EmailExtension email = new EmailExtension(emulator, "example.com");
 * </pre>
 *
 * Requires <code>officecloud_awsemulator</code> and the AWS SDK
 * <code>ses</code>, <code>s3</code> and <code>route53</code> modules as test
 * dependencies.
 *
 * @author Daniel Sagenschneider
 */
public class EmailExtension implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

	private static final String RULE_SET = "officecloud";

	private final AbstractAwsEmulatorConnectJunit emulator;

	private final String domain;

	private SesV2Client ses;

	private SesClient sesReceipt;

	private S3Client s3;

	private Route53Client route53;

	private String bucket;

	private String hostedZoneId;

	private boolean isEach = true;

	/**
	 * Instantiate.
	 *
	 * @param emulator AWS Emulator.
	 * @param domain   Domain to verify and receive email at, such as
	 *                 <code>example.com</code>.
	 */
	public EmailExtension(AbstractAwsEmulatorConnectJunit emulator, String domain) {
		this.emulator = emulator;
		this.domain = domain;
	}

	/**
	 * Obtains the verified domain.
	 *
	 * @return Verified domain.
	 */
	public String getDomain() {
		return this.domain;
	}

	/**
	 * Configures the {@link EmailSenderManagedObjectSource} as this extension sets
	 * SES up: the domain is in Route 53.
	 *
	 * @param managedObjectSource Configuration of the
	 *                            {@link EmailSenderManagedObjectSource}.
	 */
	public void configure(PropertyConfigurable managedObjectSource) {
		managedObjectSource.addProperty(EmailSenderManagedObjectSource.PROPERTY_ROUTE53, "true");
	}

	/**
	 * Obtains the {@link SesV2Client} connected to the emulator.
	 *
	 * @return {@link SesV2Client}.
	 */
	public SesV2Client getSesClient() {
		return this.ses;
	}

	/**
	 * Obtains the email received at an address, oldest first.
	 *
	 * @param address Address at the verified domain.
	 * @return {@link ReceivedEmail} instances.
	 */
	public List<ReceivedEmail> inbox(String address) {
		List<ReceivedEmail> received = new ArrayList<>();
		List<S3Object> objects = new ArrayList<>(
				this.s3.listObjectsV2((request) -> request.bucket(this.bucket).prefix("inbox/")).contents());
		objects.sort(Comparator.comparing(S3Object::lastModified).thenComparing(S3Object::key));
		for (S3Object object : objects) {
			ReceivedEmail email = new ReceivedEmail(this.s3
					.getObjectAsBytes((request) -> request.bucket(this.bucket).key(object.key())).asString(
							StandardCharsets.UTF_8));
			String recipients = String.join(",", String.valueOf(email.getTo()), String.valueOf(email.getCc()));
			if (recipients.toLowerCase().contains(address.toLowerCase())) {
				received.add(email);
			}
		}
		return received;
	}

	/**
	 * Waits for an email at an address.
	 *
	 * @param address Address at the verified domain.
	 * @param count   Number of emails expected.
	 * @return The emails received, oldest first.
	 * @throws IllegalStateException If they do not arrive within a few seconds.
	 */
	public List<ReceivedEmail> waitForInbox(String address, int count) {
		long end = System.currentTimeMillis() + 10_000;
		List<ReceivedEmail> received;
		do {
			received = this.inbox(address);
			if (received.size() >= count) {
				return received;
			}
			try {
				Thread.sleep(200);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				break;
			}
		} while (System.currentTimeMillis() < end);
		throw new IllegalStateException("Expected " + count + " emails for " + address + " but " + received.size());
	}

	/**
	 * Sets up SES.
	 *
	 * @throws Exception If fails to set up.
	 */
	protected void setUp() throws Exception {
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}
		this.ses = this.emulator.client(SesV2Client.builder());
		this.sesReceipt = this.emulator.client(SesClient.builder());
		this.s3 = this.emulator.client(S3Client.builder());
		this.route53 = this.emulator.client(Route53Client.builder());

		// The domain is in Route 53, as a deployment can use
		this.hostedZoneId = this.route53.createHostedZone(
				(request) -> request.name(this.domain).callerReference("officecloud-" + System.nanoTime()))
				.hostedZone().id();

		// The same SES set up the application describes, deployed now so tests can
		// send from the start: the identity, suppression, and DKIM in Route 53
		AwsDeployment deployment = this.emulator.getDeployment();
		SesEmailDeployment.describe(deployment.getTemplate(), this.domain, true);
		deployment.ensureDeployed();
		long end = System.currentTimeMillis() + 30_000;
		while (!"SUCCESS".equals(this.ses.getEmailIdentity((request) -> request.emailIdentity(this.domain))
				.verificationStatusAsString())) {
			if (System.currentTimeMillis() > end) {
				throw new IllegalStateException("Domain " + this.domain + " not verified");
			}
			Thread.sleep(250);
		}

		// Receive email at the domain into S3
		this.bucket = "officecloud-mail-" + Long.toHexString(System.nanoTime());
		this.s3.createBucket((request) -> request.bucket(this.bucket));
		this.s3.putBucketPolicy((request) -> request.bucket(this.bucket).policy(
				"{\"Version\":\"2012-10-17\",\"Statement\":[{\"Effect\":\"Allow\",\"Principal\":{\"Service\":\"ses.amazonaws.com\"},"
						+ "\"Action\":\"s3:PutObject\",\"Resource\":\"arn:aws:s3:::" + this.bucket + "/*\"}]}"));
		this.sesReceipt.createReceiptRuleSet((request) -> request.ruleSetName(RULE_SET));
		this.sesReceipt.createReceiptRule((request) -> request.ruleSetName(RULE_SET)
				.rule(ReceiptRule.builder().name("inbox").enabled(true).recipients(this.domain)
						.actions(ReceiptAction.builder()
								.s3Action((s3) -> s3.bucketName(this.bucket).objectKeyPrefix("inbox/")).build())
						.build()));
		this.sesReceipt.setActiveReceiptRuleSet((request) -> request.ruleSetName(RULE_SET));
	}

	/**
	 * Removes SES set up.
	 */
	protected void tearDown() {
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}
		try {
			if (this.sesReceipt != null) {
				this.sesReceipt.setActiveReceiptRuleSet((request) -> {
				});
				this.sesReceipt.deleteReceiptRuleSet((request) -> request.ruleSetName(RULE_SET));
			}
			// The identity is removed with the stack, and the hosted zone here, as
			// the emulator is kept running for the next tests
			if ((this.route53 != null) && (this.hostedZoneId != null)) {
				for (ResourceRecordSet record : this.route53
						.listResourceRecordSets((request) -> request.hostedZoneId(this.hostedZoneId))
						.resourceRecordSets()) {
					if (!"SOA".equals(record.typeAsString()) && !"NS".equals(record.typeAsString())) {
						this.route53.changeResourceRecordSets((request) -> request.hostedZoneId(this.hostedZoneId)
								.changeBatch((batch) -> batch.changes(
										(change) -> change.action("DELETE").resourceRecordSet(record))));
					}
				}
				this.route53.deleteHostedZone((request) -> request.id(this.hostedZoneId));
				this.hostedZoneId = null;
			}
		} finally {
			for (AutoCloseable client : new AutoCloseable[] { this.ses, this.sesReceipt, this.s3, this.route53 }) {
				try {
					if (client != null) {
						client.close();
					}
				} catch (Exception ex) {
					// Closing
				}
			}
			this.ses = null;
			this.sesReceipt = null;
			this.s3 = null;
			this.route53 = null;
		}
	}

	/*
	 * ================== Extension ===================
	 */

	@Override
	public void beforeAll(ExtensionContext context) throws Exception {
		this.setUp();
		this.isEach = false;
	}

	@Override
	public void beforeEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.setUp();
		}
	}

	@Override
	public void afterEach(ExtensionContext context) throws Exception {
		if (this.isEach) {
			this.tearDown();
		}
	}

	@Override
	public void afterAll(ExtensionContext context) throws Exception {
		if (!this.isEach) {
			this.tearDown();
		}
	}

}
