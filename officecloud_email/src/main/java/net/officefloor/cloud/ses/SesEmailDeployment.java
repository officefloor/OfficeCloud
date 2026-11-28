package net.officefloor.cloud.ses;

import java.util.List;
import java.util.Map;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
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
		template.afterDeployment("ses-suppression", (context) -> {
			try (SesV2Client ses = sesClient(context)) {
				ses.putAccountSuppressionAttributes((request) -> SesAccountSettings.suppression(request));
			}
		});
		if (isRoute53) {
			template.afterDeployment("ses-dkim:" + domain, (context) -> publishDkim(context, domain));
		}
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
			HostedZone zone = route53.listHostedZonesByName((request) -> request.dnsName(domain)).hostedZones().stream()
					.filter((candidate) -> candidate.name().equalsIgnoreCase(zoneName)
							|| candidate.name().equalsIgnoreCase(domain))
					.findFirst()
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

}
