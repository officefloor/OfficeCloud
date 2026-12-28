package net.officefloor.cloud.ses;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.AfterDeploymentType;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.route53.Route53Client;
import software.amazon.awssdk.services.route53.model.HostedZone;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/**
 * <p>
 * Describes SES in the {@link CloudFormationTemplate}: the domain identity
 * emails are sent from, with Easy DKIM, and permission to send from it only.
 * <p>
 * Once the stack exists, addresses that bounce or complain are suppressed, as
 * set by {@link SesAccountSettings}, and, when the domain is in Route 53, its
 * DKIM records are published so the domain is verified. Otherwise a person
 * adds the three DKIM records at their DNS provider.
 *
 * @author Daniel Sagenschneider
 */
public class SesEmailDeployment {

	/**
	 * Obtains the address alone, without a display name, with its domain in lower
	 * case.
	 *
	 * @param from Address, such as <code>Example &lt;No-Reply@Example.org&gt;</code>.
	 * @return Address, such as <code>No-Reply@example.org</code>.
	 */
	public static String addressOf(String from) {
		int start = from.lastIndexOf('<');
		String address = (start >= 0) ? from.substring(start + 1, from.indexOf('>', start)) : from;
		address = address.trim();
		if ((address.indexOf('@') <= 0) || address.endsWith("@")) {
			throw new IllegalArgumentException("Not an email address");
		}
		int at = address.lastIndexOf('@');
		return address.substring(0, at) + "@" + address.substring(at + 1).toLowerCase(java.util.Locale.ROOT);
	}

	/**
	 * Obtains the domain of an address, such as <code>example.com</code> from
	 * <code>Example &lt;no-reply@example.com&gt;</code>.
	 *
	 * @param address Address.
	 * @return Domain.
	 */
	public static String domainOf(String address) {
		String domain = address.substring(address.lastIndexOf('@') + 1).trim();
		if (domain.endsWith(">")) {
			domain = domain.substring(0, domain.length() - 1);
		}
		if (domain.isEmpty()) {
			throw new IllegalArgumentException("Not an email address");
		}
		return domain.toLowerCase(java.util.Locale.ROOT);
	}

	/**
	 * Obtains the logical id of the domain identity.
	 *
	 * @param domain Domain.
	 * @return Logical id.
	 */
	public static String identityLogicalId(String domain) {
		return CloudFormationTemplate.logicalId("EmailIdentity", domain);
	}

	/**
	 * Describes SES for sending from the domain.
	 *
	 * @param template   {@link CloudFormationTemplate}.
	 * @param domain     Domain emails are sent from.
	 * @param isRoute53  Whether the domain is in Route 53, so its DKIM records
	 *                   are published there.
	 */
	public static void describe(CloudFormationTemplate template, String domain, boolean isRoute53) {

		// Domain identity, with Easy DKIM
		template.addResource(identityLogicalId(domain), "AWS::SES::EmailIdentity", Map.of("EmailIdentity", domain));

		// Send from this identity only
		template.allow(List.of("ses:SendEmail"), CloudFormationTemplate
				.sub("arn:${AWS::Partition}:ses:${AWS::Region}:${AWS::AccountId}:identity/" + domain));

		// Once the stack exists
		template.afterDeployment(Suppression.TYPE, Suppression.TYPE, Map.of());
		if (isRoute53) {
			template.afterDeployment(Dkim.TYPE + ":" + domain, Dkim.TYPE, Map.of(Dkim.DOMAIN, domain));
		}
	}

	/**
	 * Describes sending from one verified address, rather than a domain. The
	 * address is verified outside the stacks, so it is kept when the application
	 * is removed.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param address  Address emails are sent from.
	 */
	public static void describeAddress(CloudFormationTemplate template, String address) {
		template.allow(List.of("ses:SendEmail"), CloudFormationTemplate
				.sub("arn:${AWS::Partition}:ses:${AWS::Region}:${AWS::AccountId}:identity/" + address));
		template.afterDeployment(Suppression.TYPE, Suppression.TYPE, Map.of());
		template.afterDeployment(AddressIdentity.TYPE + ":" + address, AddressIdentity.TYPE,
				Map.of(AddressIdentity.ADDRESS, address));
	}

	/**
	 * Publishes the domain's DKIM records in its Route 53 hosted zone. Safe to
	 * run again.
	 *
	 * @param context {@link AfterDeploymentContext}.
	 * @param domain  Domain.
	 */
	private static void publishDkim(AfterDeploymentContext context, String domain) {
		List<String> tokens;
		try (SesV2Client ses = sesClient(context)) {
			tokens = ses.getEmailIdentity((request) -> request.emailIdentity(domain)).dkimAttributes().tokens();
		}
		try (Route53Client route53 = context
				.configure(Route53Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder())).build()) {
			String zoneName = domain + ".";
			Optional<HostedZone> found = route53.listHostedZonesByName((request) -> request.dnsName(domain)).hostedZones().stream()
					.filter((candidate) -> candidate.name().equalsIgnoreCase(zoneName)
							|| candidate.name().equalsIgnoreCase(domain))
					.findFirst();
			if (found.isEmpty() && context.getEndpoint().isPresent()) {
				return; // run locally, where the domain's zone is not made and no email leaves
			}
			HostedZone zone = found
					.orElseThrow(() -> new IllegalStateException("No Route 53 hosted zone for " + domain));
			for (String token : tokens) {
				route53.changeResourceRecordSets((request) -> request.hostedZoneId(zone.id())
						.changeBatch((batch) -> batch.changes((change) -> change.action("UPSERT")
								.resourceRecordSet((record) -> record.name(token + "._domainkey." + domain).type("CNAME")
										.ttl(1800L).resourceRecords((value) -> value.value(token + ".dkim.amazonses.com"))))));
			}
		}
	}

	private static SesV2Client sesClient(AfterDeploymentContext context) {
		return context.configure(SesV2Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder())).build();
	}

	/**
	 * All access is static.
	 */
	private SesEmailDeployment() {
	}

	/**
	 * Stops sending to addresses that bounced or complained, for the account.
	 */
	public static class Suppression implements AfterDeploymentType {

		/**
		 * Type of the work.
		 */
		public static final String TYPE = "ses-suppression";

		@Override
		public String getType() {
			return TYPE;
		}

		@Override
		public void run(Map<String, Object> settings, AfterDeploymentContext context) throws Exception {
			try (SesV2Client ses = sesClient(context)) {
				ses.putAccountSuppressionAttributes((request) -> SesAccountSettings.suppression(request));
			}
		}
	}

	/**
	 * Publishes the domain's DKIM records in its Route 53 hosted zone.
	 */
	public static class Dkim implements AfterDeploymentType {

		/**
		 * Type of the work.
		 */
		public static final String TYPE = "ses-dkim";

		/**
		 * Setting of the domain.
		 */
		public static final String DOMAIN = "Domain";

		@Override
		public String getType() {
			return TYPE;
		}

		@Override
		public void run(Map<String, Object> settings, AfterDeploymentContext context) throws Exception {
			publishDkim(context, (String) settings.get(DOMAIN));
		}
	}

	/**
	 * Asks SES to verify an address, unless it already has. SES emails the
	 * address a link to follow. Never removed, so it is followed only once.
	 */
	public static class AddressIdentity implements AfterDeploymentType {

		/**
		 * Type of the work.
		 */
		public static final String TYPE = "ses-address";

		/**
		 * Setting of the address.
		 */
		public static final String ADDRESS = "Address";

		@Override
		public String getType() {
			return TYPE;
		}

		@Override
		public void run(Map<String, Object> settings, AfterDeploymentContext context) throws Exception {
			String address = (String) settings.get(ADDRESS);
			try (SesV2Client ses = sesClient(context)) {
				try {
					ses.getEmailIdentity((request) -> request.emailIdentity(address));
				} catch (software.amazon.awssdk.services.sesv2.model.NotFoundException ex) {
					ses.createEmailIdentity((request) -> request.emailIdentity(address));
				}
			}
		}
	}

}
