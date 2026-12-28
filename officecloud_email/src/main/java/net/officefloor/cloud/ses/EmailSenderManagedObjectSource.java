package net.officefloor.cloud.ses;

import java.util.Map;
import java.util.function.Supplier;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.email.EmailSender;
import net.officefloor.cloud.ses.test.SesLocalMailbox;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.ManagedObjectExecuteContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectService;
import net.officefloor.frame.api.managedobject.source.ManagedObjectServiceContext;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSourceContext;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/**
 * {@link ManagedObjectSource} providing an {@link EmailSender} through Amazon
 * SES.
 *
 * @author Daniel Sagenschneider
 */
public class EmailSenderManagedObjectSource extends AbstractManagedObjectSource<None, None>
		implements ManagedObject {

	/**
	 * Property for the address emails are sent from, such as
	 * <code>no-reply@example.com</code>. Must be at a verified SES identity.
	 */
	public static final String PROPERTY_FROM = "from";

	/**
	 * Property for the SES configuration set. Optional.
	 */
	public static final String PROPERTY_CONFIGURATION_SET = "configuration.set";

	/**
	 * Property, <code>true</code> when the sending domain is in Route 53, so its
	 * DKIM records are published there and it is verified without a person
	 * changing DNS. A Route 53 hosted zone costs money each month. By default
	 * <code>true</code> only when sending from the application's own domain,
	 * whose hosted zone the hosting keeps.
	 */
	public static final String PROPERTY_ROUTE53 = "route53";

	/**
	 * <p>
	 * Property for what SES verifies: <code>domain</code>, the default, the whole
	 * domain of the address emails are sent from; or <code>address</code>, only
	 * that address, such as a person's own for a check, where they cannot change
	 * the domain's DNS.
	 * <p>
	 * An address is verified by SES emailing it a link to follow. It is kept when
	 * the application is removed, so the link is followed only once.
	 */
	public static final String PROPERTY_VERIFY = "verify";

	private AwsDeployment deployment;

	private String from;

	private String configurationSet;

	private Supplier<SesV2Client> clientFactory;

	private SesV2Client client;

	private EmailSender sender;

	/*
	 * ====================== ManagedObjectSource ==========================
	 */

	@Override
	protected void loadSpecification(SpecificationContext context) {
		context.addProperty(PROPERTY_FROM, "From address");
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		ManagedObjectSourceContext<None> mosContext = context.getManagedObjectSourceContext();
		this.from = mosContext.getProperty(PROPERTY_FROM);
		if ((this.from.indexOf('@') <= 0) || this.from.contains("\r") || this.from.contains("\n")) {
			throw new IllegalArgumentException(PROPERTY_FROM + " must be an email address");
		}
		this.configurationSet = mosContext.getProperty(PROPERTY_CONFIGURATION_SET, null);
		this.clientFactory = SesConnect.getSesClientFactory();
		context.setObjectClass(EmailSender.class);

		// Describe SES for the deployment (no side effects)
		this.deployment = AwsDeployment.getCurrent().orElse(null);
		if (this.deployment != null) {
			String verify = mosContext.getProperty(PROPERTY_VERIFY, "domain");
			switch (verify) {
			case "domain":
				String domain = SesEmailDeployment.domainOf(this.from);
				boolean isOwn = FrontDoor.keptDomain(mosContext.getClassLoader()).map(domain::equals).orElse(false);
				SesEmailDeployment.describe(this.deployment.getTemplate(), domain,
						Boolean.parseBoolean(mosContext.getProperty(PROPERTY_ROUTE53, String.valueOf(isOwn))));
				break;
			case "address":
				SesEmailDeployment.describeAddress(this.deployment.getTemplate(), SesEmailDeployment.addressOf(this.from));
				break;
			default:
				throw new IllegalArgumentException(PROPERTY_VERIFY + " must be domain or address, not " + verify);
			}

			// Run locally, emails are caught rather than sent
			this.deployment.getTemplate().localStandIn(SesLocalMailbox.TYPE, SesLocalMailbox.TYPE, Map.of());
		}
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {

		// Ensure SES is set up, such as in AWS Emulator
		if (this.deployment != null) {
			this.deployment.ensureDeployed();
		}

		context.addService(new ManagedObjectService<None>() {

			@Override
			public void startServicing(ManagedObjectServiceContext<None> serviceContext) throws Exception {
				EmailSenderManagedObjectSource source = EmailSenderManagedObjectSource.this;
				source.client = source.clientFactory.get();
				source.sender = new SesEmailSender(source.client, source.from, source.configurationSet);
			}

			@Override
			public void stopServicing() {
				EmailSenderManagedObjectSource source = EmailSenderManagedObjectSource.this;
				if (source.client != null) {
					source.client.close();
				}
				source.client = null;
				source.sender = null;
			}
		});
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return this;
	}

	/*
	 * ======================= ManagedObject ===========================
	 */

	@Override
	public Object getObject() throws Throwable {
		return this.sender;
	}

}
