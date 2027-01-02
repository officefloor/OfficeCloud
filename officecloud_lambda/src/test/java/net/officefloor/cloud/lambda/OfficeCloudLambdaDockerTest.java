package net.officefloor.cloud.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.awsemulator.lambda.JavaLambdaContainer;
import net.officefloor.cloud.awsemulator.lambda.LocalFunctionUrl;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.FrontDoor;
import net.officefloor.compile.OfficeFloorCompiler;
import software.amazon.awssdk.services.cloudformation.CloudFormationClient;
import software.amazon.awssdk.services.cloudformation.model.StackSummary;

/**
 * End to end: the application runs in AWS's Lambda Java image, is reached over
 * real HTTPS through a local function URL, and uses DynamoDB in AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class OfficeCloudLambdaDockerTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	private static JavaLambdaContainer lambda;

	private static LocalFunctionUrl functionUrl;

	private static HttpClient client;

	@BeforeAll
	public static void start() throws Exception {
		if (AbstractAwsEmulatorConnectJunit.isSkipAwsEmulator()) {
			return;
		}

		// Describe the application while compiling, and deploy what it needs
		DockerTestApplication.describing = true;
		try {
			OfficeFloorCompiler compiler = OfficeFloorCompiler.newOfficeFloorCompiler(null);
			if (compiler.compile("OfficeFloor") == null) {
				throw new IllegalStateException("Failed to compile the application");
			}
		} finally {
			DockerTestApplication.describing = false;
		}
		emulator.getDeployment().ensureDeployed();

		// Run the application in the Lambda image, behind a local function URL
		lambda = new JavaLambdaContainer(emulator,
				new JavaLambdaContainer.Configuration(OfficeCloudLambda.class.getName() + "::handleRequest")
						.currentClassPath().environment(DockerTestApplication.ENVIRONMENT_VARIABLE, "true")
						.environment(AwsDeployment.environmentVariable(DockerTestApplication.GREETING_SETTING),
								"Hello from the template"));
		functionUrl = new LocalFunctionUrl(new LocalFunctionUrl.Configuration(lambda));
		client = HttpClient.newBuilder().sslContext(functionUrl.getSslContext()).build();
	}

	@AfterAll
	public static void stop() throws Exception {
		if (functionUrl != null) {
			functionUrl.close();
		}
		if (lambda != null) {
			lambda.close();
		}
	}

	@UsesAwsEmulatorTest
	public void itemsKeptInDynamoDb() throws Exception {
		URI item = functionUrl.getUrl().resolve("/api/items/first");

		// Store, through the function, into DynamoDB
		HttpResponse<String> put = client.send(signed(HttpRequest.newBuilder(item).header("Content-Type", "text/plain"), "First item").build(), BodyHandlers.ofString());
		assertEquals(204, put.statusCode(), put.body());
		List<String> cookies = put.headers().allValues("Set-Cookie");
		assertEquals(1, cookies.size(), cookies.toString());
		assertTrue(cookies.get(0).startsWith("__Host-officecloud_test=saved"), cookies.get(0));
		assertTrue(cookies.get(0).contains("Secure"), cookies.get(0));

		// Read it back
		HttpResponse<String> get = client.send(HttpRequest.newBuilder(item).GET().build(), BodyHandlers.ofString());
		assertEquals(200, get.statusCode(), get.body());
		assertEquals("First item", get.body());
		assertEquals("text/plain", get.headers().firstValue("Content-Type").orElse(null));

		// Unknown item
		HttpResponse<String> missing = client.send(
				HttpRequest.newBuilder(functionUrl.getUrl().resolve("/api/items/none")).GET().build(),
				BodyHandlers.ofString());
		assertEquals(404, missing.statusCode());
	}

	@UsesAwsEmulatorTest
	public void filesKeptInS3() throws Exception {
		URI file = functionUrl.getUrl().resolve("/api/files/note.txt");

		// Store, through the function, into the bucket named by the stack's setting
		HttpResponse<String> put = client.send(signed(HttpRequest.newBuilder(file).header("Content-Type", "text/plain"), "A note").build(), BodyHandlers.ofString());
		assertEquals(204, put.statusCode(), put.body());
		HttpResponse<String> get = client.send(HttpRequest.newBuilder(file).GET().build(), BodyHandlers.ofString());
		assertEquals(200, get.statusCode(), get.body());
		assertEquals("A note", get.body());

		// Download address made in the function, in path style, used from outside
		HttpResponse<String> address = client.send(
				HttpRequest.newBuilder(URI.create(file + "?download")).GET().build(), BodyHandlers.ofString());
		assertEquals(200, address.statusCode(), address.body());
		URI download = URI.create(address.body());
		assertEquals("localhost", download.getHost(), "Path style, not a bucket host name");
		SSLContext ssl = SSLContext.getInstance("TLS");
		ssl.init(null, emulator.getTrustManagers(), null);
		HttpResponse<String> downloaded = HttpClient.newBuilder().sslContext(ssl).build()
				.send(HttpRequest.newBuilder(download).GET().build(), BodyHandlers.ofString());
		assertEquals(200, downloaded.statusCode(), downloaded.body());
		assertEquals("A note", downloaded.body());
	}

	@UsesAwsEmulatorTest
	public void bodyMustBeSignedAsThroughCloudFront() throws Exception {
		HttpResponse<String> unsigned = client.send(
				HttpRequest.newBuilder(functionUrl.getUrl().resolve("/api/items/unsigned"))
						.header("Content-Type", "text/plain").PUT(HttpRequest.BodyPublishers.ofString("Unsigned"))
						.build(),
				BodyHandlers.ofString());
		assertEquals(403, unsigned.statusCode());
	}

	@UsesAwsEmulatorTest
	public void webhookNeedsNoHash() throws Exception {
		HttpResponse<String> webhook = client.send(
				HttpRequest.newBuilder(functionUrl.getUrl().resolve("/api/webhooks/echo"))
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString("{\"id\":  \"caf\u00e9\"}\n")).build(),
				BodyHandlers.ofString());
		assertEquals(200, webhook.statusCode(), webhook.body());
		assertEquals("{\"id\":  \"caf\u00e9\"}\n", webhook.body(), "Unchanged, as its signature covers it");
	}

	/**
	 * PUT with the SHA 256 of the body, as a front end must send through
	 * CloudFront.
	 */
	private static HttpRequest.Builder signed(HttpRequest.Builder request, String body) {
		byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		return request.header("x-amz-content-sha256", LocalFunctionUrl.sha256(bytes))
				.PUT(HttpRequest.BodyPublishers.ofByteArray(bytes));
	}

	@UsesAwsEmulatorTest
	public void hostingDeployedFromTemplate() {
		try (CloudFormationClient cloudFormation = emulator.client(CloudFormationClient.builder())) {
			Set<String> deployed = new HashSet<>();
			for (StackSummary stack : cloudFormation.listStacks().stackSummaries()) {
				if (stack.stackName().startsWith("officecloud-test-")
						&& stack.stackStatusAsString().endsWith("_COMPLETE")
						&& !stack.stackStatusAsString().startsWith("DELETE")) {
					cloudFormation.describeStackResources((request) -> request.stackName(stack.stackName()))
							.stackResources().forEach((resource) -> deployed.add(resource.logicalResourceId()));
				}
			}
			for (String resource : new String[] { LambdaDeployment.roleId("app"), LambdaDeployment.logGroupId("app"),
					"OriginAccessApp", FrontDoor.DISTRIBUTION, FrontDoor.WEB_ACL, FrontDoor.ALERTS_TOPIC,
					FrontDoor.REQUESTS_ALARM }) {
				assertTrue(deployed.contains(resource), resource + " in " + deployed);
			}
		}
	}

	@UsesAwsEmulatorTest
	public void settingsArriveAsEnvironmentVariables() throws Exception {
		HttpResponse<String> response = client.send(
				HttpRequest.newBuilder(functionUrl.getUrl().resolve("/api/greeting")).GET().build(),
				BodyHandlers.ofString());
		assertEquals(200, response.statusCode(), response.body());
		assertEquals("Hello from the template", response.body());
	}

	/**
	 * Called as AWS's rule does, on Lambda's own runtime, which says when the work
	 * fails.
	 */
	@UsesAwsEmulatorTest
	public void workOnSchedule() throws Exception {
		functionUrl.callSchedule("/api/schedule/greeting");
		HttpResponse<String> response = client.send(
				HttpRequest.newBuilder(functionUrl.getUrl().resolve("/api/files/scheduled")).GET().build(),
				BodyHandlers.ofString());
		assertEquals("Hello from the template", response.body());

		String failure = org.junit.jupiter.api.Assertions
				.assertThrows(java.io.IOException.class, () -> functionUrl.callSchedule("/api/schedule/fails"))
				.getMessage();
		assertTrue(failure.contains("/api/schedule/fails on its schedule answered 500"), failure);

		assertEquals(403, client.send(HttpRequest.newBuilder(functionUrl.getUrl().resolve("/api/schedule/greeting"))
				.GET().build(), BodyHandlers.ofString()).statusCode(), "Refused to a request");
	}

	@UsesAwsEmulatorTest
	public void frontEndSharesOriginWithFunction(@TempDir Path frontEnd) throws Exception {
		Files.writeString(frontEnd.resolve("index.html"), "<html>Front end</html>");
		try (LocalFunctionUrl cloudFront = new LocalFunctionUrl(
				new LocalFunctionUrl.Configuration(lambda).frontEnd(frontEnd, "/api/"))) {
			HttpClient browser = HttpClient.newBuilder().sslContext(cloudFront.getSslContext()).build();

			// Front end, including paths of the front end's own routing
			for (String path : new String[] { "/", "/index.html", "/account/settings" }) {
				HttpResponse<String> page = browser.send(
						HttpRequest.newBuilder(cloudFront.getUrl().resolve(path)).GET().build(),
						BodyHandlers.ofString());
				assertEquals(200, page.statusCode(), path);
				assertEquals("<html>Front end</html>", page.body(), path);
			}

			// Function, on the same origin
			HttpResponse<String> api = browser.send(
					HttpRequest.newBuilder(cloudFront.getUrl().resolve("/api/greeting")).GET().build(),
					BodyHandlers.ofString());
			assertEquals("Hello from the template", api.body());
		}
	}

}
