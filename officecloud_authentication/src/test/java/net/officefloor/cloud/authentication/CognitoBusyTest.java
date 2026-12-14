package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.activity.compose.build.ComposeArchitect;
import net.officefloor.activity.compose.build.ComposeEmployer;
import net.officefloor.cloud.authentication.test.CognitoExtension;
import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.dynamodb.DynamoDbConnect;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import net.officefloor.cloud.secrets.SecretsManagedObjectSource;
import net.officefloor.cloud.secrets.test.SecretsExtension;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.mock.MockHttpResponse;
import net.officefloor.server.http.mock.MockHttpServer;
import net.officefloor.web.compile.WebCompileOfficeFloor;
import net.officefloor.web.security.build.HttpSecurityArchitect;
import net.officefloor.web.security.build.HttpSecurityArchitectEmployer;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.client.config.SdkAdvancedClientOption;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests that sign in answers <code>503</code> with <code>Retry-After</code>
 * when the sessions table's capacity is used up, against AWS Emulator, which
 * enforces DynamoDB capacity.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoBusyTest {

	private static final String USER = "busy-user";

	private static final String PASSWORD = "Local-Passw0rd!";

	private static final String TABLE = "busy_sessions";

	private static final ObjectMapper mapper = new ObjectMapper();

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension().adjust(DynamoDbExtension.TABLE_TYPE,
			DynamoDbExtension.capacity(1, 1)); // less than one session write needs

	@RegisterExtension
	@Order(2)
	static final SecretsExtension secrets = new SecretsExtension(emulator);

	@RegisterExtension
	@Order(3)
	static final CognitoExtension cognito = new CognitoExtension(emulator, secrets).user(USER, PASSWORD);

	private static MockHttpServer server;

	private static OfficeFloor officeFloor;

	@BeforeAll
	public static void startServer() throws Exception {
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		// No AWS SDK retries, so the throttling shows at once
		DynamoDbConnect.setDynamoDbClientFactory(() -> emulator.configure(DynamoDbClient.builder())
				.overrideConfiguration((override) -> override
						.putAdvancedOption(SdkAdvancedClientOption.DISABLE_HOST_PREFIX_INJECTION, true)
						.retryStrategy(AwsRetryStrategy.doNotRetry()))
				.build());

		WebCompileOfficeFloor compiler = new WebCompileOfficeFloor();
		compiler.mockHttpServer((mock) -> server = mock);
		compiler.web((context) -> {
			OfficeArchitect office = context.getOfficeArchitect();
			office.addOfficeManagedObjectSource("SECRETS", SecretsManagedObjectSource.class.getName())
					.addOfficeManagedObject("SECRETS", ManagedObjectScope.THREAD);
			ComposeArchitect compose = ComposeEmployer.employComposeArchitect(office, context.getOfficeSourceContext());
			HttpSecurityArchitect security = HttpSecurityArchitectEmployer.employHttpSecurityArchitect(
					context.getWebArchitect(), compose, office, context.getOfficeSourceContext());
			CognitoHttpSecurity.addCognitoSecurity("COGNITO", TABLE, "https://app.example.com", security, office,
					cognito::configure);
			CognitoHttpSecurity.addLoginEndpoints("/auth", context.getWebArchitect(), office);
			security.informWebArchitect();
		});
		officeFloor = compiler.compileAndOpenOfficeFloor();
	}

	@AfterAll
	public static void stopServer() throws Exception {
		try {
			if (officeFloor != null) {
				officeFloor.close();
			}
		} finally {
			// Thread local, so would leak into the test classes run after
			DynamoDbConnect.setDynamoDbClientFactory(null);
		}
	}

	@UsesAwsEmulatorTest
	public void busyStoreAnswers503() throws Exception {
		String body = mapper.writeValueAsString(Map.of("username", USER, "password", PASSWORD));
		MockHttpResponse busy = null;
		for (int i = 0; (i < 20) && (busy == null); i++) {
			MockHttpResponse response = server.send(MockHttpServer.mockRequest("/auth/login").method(HttpMethod.POST)
					.header("Content-Type", "application/json").header("Accept", "application/json").entity(body));
			if (response.getStatus() == HttpStatus.SERVICE_UNAVAILABLE) {
				busy = response;
			} else {
				assertEquals(HttpStatus.OK, response.getStatus(), "Signs in while capacity remains");
			}
		}
		assertTrue(busy != null, "One write unit a second must run out");
		assertEquals(BusyAnswerKeyValueStore.RETRY_AFTER_SECONDS, busy.getHeader("Retry-After").getValue());
		assertEquals("no-store", busy.getHeader("Cache-Control").getValue());
		assertNull(busy.getCookie(CognitoSessions.SESSION_COOKIE), "No session started");
		String entity = busy.getEntity(StandardCharsets.UTF_8);
		assertFalse(entity.contains("Exception"), "No stack trace: " + entity);
	}

}
