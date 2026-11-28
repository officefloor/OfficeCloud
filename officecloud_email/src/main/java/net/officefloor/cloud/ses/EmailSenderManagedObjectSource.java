package net.officefloor.cloud.ses;

import java.util.function.Supplier;

import net.officefloor.cloud.email.EmailSender;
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
	}

	@Override
	public void start(ManagedObjectExecuteContext<None> context) throws Exception {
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
