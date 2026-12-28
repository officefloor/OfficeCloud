package net.officefloor.cloud.ses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.cloud.cloudformation.LocalMessage;
import net.officefloor.cloud.cloudformation.LocalStandIn;
import net.officefloor.cloud.cloudformation.LocalStandInType;
import net.officefloor.cloud.email.Email;
import net.officefloor.cloud.ses.test.SesLocalMailbox;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/**
 * Tests the {@link SesLocalMailbox} catches what the application sends through
 * SES's own client, to anyone.
 *
 * @author Daniel Sagenschneider
 */
public class SesLocalMailboxTest {

	@Test
	public void catchesEmailsSent() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		String origin = "http://127.0.0.1:" + server.getAddress().getPort();

		// Started as a local run starts it, found by its type
		try (LocalStandInType.Started started = new LocalStandIn("mail", SesLocalMailbox.TYPE, Map.of(), null)
				.start(null, context(origin))) {
			started.getRoutes().forEach(server::createContext);
			server.start();
			assertEquals(List.of(), started.getMessages().get().get(), "None to start");

			// Sent as the application's function does, given the stand in's environment
			try (SesV2Client client = SesConnect.local(SesV2Client.builder().region(Region.AP_SOUTHEAST_2)
					.credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"))),
					started.getEnvironment().get(SesConnect.LOCAL_VARIABLE)).build()) {
				SesEmailSender sender = new SesEmailSender(client, "Shop <hello@example.com>", null);
				String id = sender.send(Email.builder().to("anyone@not-verified.example").cc("copy@example.com")
						.subject("Your r\u00e9ceipt").text("Thank you").html("<b>Thank you</b>").build());
				sender.send(Email.builder().to("next@example.com").subject("Plain").text("Words").build());

				List<LocalMessage> messages = started.getMessages().get().get();
				assertEquals(2, messages.size());
				LocalMessage receipt = messages.get(0);
				assertEquals("ses-" + id, receipt.id());
				assertEquals(LocalMessage.EMAIL, receipt.kind());
				assertEquals("anyone@not-verified.example, copy@example.com", receipt.to());
				assertEquals("Shop <hello@example.com>", receipt.from());
				assertEquals("Your r\u00e9ceipt", receipt.subject());
				assertEquals("Thank you", receipt.text());
				assertEquals("<b>Thank you</b>", receipt.html());
				assertTrue(Math.abs(System.currentTimeMillis() - receipt.sent()) < 60_000);
				assertNull(messages.get(1).html());
			}
		} finally {
			server.stop(0);
		}
	}

	private static AfterDeploymentContext context(String origin) {
		return new AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				assertEquals(FrontDoor.ORIGIN_SETTING, name);
				return origin;
			}

			@Override
			public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
				throw new UnsupportedOperationException();
			}

			@Override
			public Optional<URI> getEndpoint() {
				return Optional.empty();
			}

			@Override
			public String readSecret(String name) {
				throw new UnsupportedOperationException();
			}

			@Override
			public void writeSecret(String name, String value) {
				throw new UnsupportedOperationException();
			}
		};
	}

}
