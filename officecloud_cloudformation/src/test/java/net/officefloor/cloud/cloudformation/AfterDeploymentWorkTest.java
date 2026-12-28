package net.officefloor.cloud.cloudformation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;

/**
 * Tests {@link AfterDeploymentWork} saved as data, so a deployer can run it
 * from the application's files.
 *
 * @author Daniel Sagenschneider
 */
public class AfterDeploymentWorkTest {

	/**
	 * Settings each run of {@link Recorded} was given.
	 */
	static final List<Map<String, Object>> runs = new ArrayList<>();

	/**
	 * Work type found through the service file of the tests.
	 */
	public static class Recorded implements AfterDeploymentType {

		@Override
		public String getType() {
			return "recorded";
		}

		@Override
		public List<AfterDeploymentAsk> getAsks(Map<String, Object> settings, AfterDeploymentContext deployed) {
			return (deployed != null) ? List.of()
					: List.of(new AfterDeploymentAsk("owner.password", "Owner's password", true, null,
							(answer) -> (answer.length() < 12) ? "Use at least 12 characters" : null));
		}

		@Override
		public void run(Map<String, Object> settings, AfterDeploymentContext context) {
			runs.add(settings);
		}
	}

	private static final AfterDeploymentContext CONTEXT = new AfterDeploymentContext() {

		@Override
		public String getSetting(String name) {
			return null;
		}

		@Override
		public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
			return builder;
		}

		@Override
		public Optional<URI> getEndpoint() {
			return Optional.empty();
		}

		@Override
		public String readSecret(String name) {
			return null;
		}

		@Override
		public void writeSecret(String name, String value) {
		}
	};

	@Test
	public void savedInDefinitionAndRunFromIt(@TempDir Path directory) throws Exception {
		CloudFormationTemplate described = new CloudFormationTemplate();
		Map<String, Object> settings = new LinkedHashMap<>();
		settings.put("Bucket", "files");
		settings.put("Origins", List.of("https://app.example.com"));
		settings.put("Count", 2);
		settings.put("On", true);
		described.afterDeployment("recorded:files", "recorded", settings);
		described.afterDeployment("recorded:files", "recorded", Map.of("Bucket", "other")); // only once

		// Through the definition, as the key command reads it
		ComponentDefinition definition = ComponentDefinition.read(ComponentDefinition.write(described, "app"));
		ApplicationAssembly assembly = new ApplicationAssembly(List.of(definition));
		AfterDeploymentWork work = assembly.getTemplate().getAfterDeployments().get("recorded:files");
		assertEquals("recorded", work.getType());
		assertEquals("app", work.getComponent(), "Component the work is for");

		// In the manifest, for the deployer
		assembly.write(directory);
		String manifest = Files.readString(directory.resolve(ApplicationAssembly.MANIFEST_FILE));
		assertTrue(manifest.contains(
				"{\"Id\":\"recorded:files\",\"Type\":\"recorded\",\"Settings\":{\"Bucket\":\"files\",\"Origins\":[\"https://app.example.com\"],\"Count\":2,\"On\":true},\"Component\":\"app\"}"),
				manifest);

		// Run with the module's code
		runs.clear();
		work.run(CONTEXT);
		assertEquals(1, runs.size());
		assertEquals("files", runs.get(0).get("Bucket"));
		assertEquals(List.of("https://app.example.com"), runs.get(0).get("Origins"));
	}

	@Test
	public void asksOnlyWhenNeeded() throws Exception {
		AfterDeploymentWork work = new AfterDeploymentWork("recorded:ask", "recorded", Map.of(), "app");

		// Not yet deployed, so asks
		List<AfterDeploymentAsk> asks = work.getAsks(null);
		assertEquals(1, asks.size());
		AfterDeploymentAsk ask = asks.get(0);
		assertTrue(ask.isSecret());
		assertEquals("OFFICECLOUD_OWNER_PASSWORD", ask.getVariable());
		assertEquals("Use at least 12 characters", ask.check("short"));
		assertEquals(null, ask.check("long enough password"));
		assertFalse(ask.toString().contains("short"), "Never shows an answer");

		// Already deployed, so nothing asked
		assertEquals(List.of(), work.getAsks(CONTEXT));
	}

	@Test
	public void readsNothingByDefault() throws Exception {
		AfterDeploymentWork work = new AfterDeploymentWork("recorded:read", "recorded", Map.of(), "app");
		assertEquals(null, work.read(CONTEXT), "Keeps nothing to read");
	}

	@Test
	public void runAgainWithFurtherSettings() throws Exception {
		AfterDeploymentWork work = new AfterDeploymentWork("recorded:again", "recorded", Map.of("Bucket", "files"),
				"app");
		runs.clear();
		work.with(Map.of("Mode", "user")).run(CONTEXT);
		assertEquals(Map.of("Bucket", "files", "Mode", "user"), runs.get(0));
		assertEquals(Map.of("Bucket", "files"), work.getSettings(), "Described work unchanged");
	}

	@Test
	public void typeWithoutModuleNamed() {
		AfterDeploymentWork work = new AfterDeploymentWork("missing:x", "not-provided", Map.of(), "app");
		IllegalStateException failure = assertThrows(IllegalStateException.class, () -> work.run(CONTEXT));
		assertTrue(failure.getMessage().contains("not-provided"), failure.getMessage());
	}

	@Test
	public void settingsMustBeData() {
		assertThrows(IllegalArgumentException.class,
				() -> new AfterDeploymentWork("a", "recorded", Map.of("Client", new Object()), null));
		assertThrows(IllegalArgumentException.class, () -> new AfterDeploymentWork("a", "Not Valid", Map.of(), null));
	}

}
