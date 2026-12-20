package net.officefloor.cloud.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.maven.plugin.MojoFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.ObjectMapper;

/**
 * Tests the <code>description</code> goal completing and checking a
 * component's description for the AI.
 *
 * @author Daniel Sagenschneider
 */
public class DescriptionMojoTest {

	/**
	 * Folder of this module, standing in for the component's.
	 */
	private static final Path MODULE = Path.of("").toAbsolutePath();

	/**
	 * Description of the example component.
	 */
	private static final Path EXAMPLE = MODULE.resolve("src/test/resources/example");

	private static DescriptionMojo mojo(Path written, Path output) {
		DescriptionMojo mojo = new DescriptionMojo();
		mojo.basedir = MODULE.toFile();
		mojo.descriptionDirectory = written.toFile();
		mojo.exampleResources = MODULE.resolve("src/test/example").toFile();
		mojo.outputDirectory = output.toFile();
		mojo.testOutputDirectory = MODULE.resolve("target/test-classes").toFile();
		mojo.compileSourceRoots = List.of(MODULE.resolve("src/main/java").toString());
		mojo.testCompileSourceRoots = List.of(MODULE.resolve("src/test/java").toString());
		String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
		mojo.testClasspathElements = Arrays.asList(classPath.split(File.pathSeparator));
		return mojo;
	}

	/**
	 * Copies the example's description, changed, as written.
	 */
	private static Path written(Path folder, String description, String guide) throws Exception {
		Files.writeString(folder.resolve("description.json"),
				(description != null) ? description : Files.readString(EXAMPLE.resolve("description.json")));
		Files.writeString(folder.resolve("description.md"),
				(guide != null) ? guide : Files.readString(EXAMPLE.resolve("description.md")));
		return folder;
	}

	@Test
	@SuppressWarnings("unchecked")
	public void completesDescription(@TempDir Path written, @TempDir Path output) throws Exception {
		mojo(written(written, null, null), output).execute();

		// Services from compiling the example
		Map<String, Object> description = new ObjectMapper()
				.readValue(output.resolve(DescriptionMojo.DESCRIPTION_ENTRY).toFile(), Map.class);
		assertEquals(List.of("name", "summary", "useWhen", "services", "configuration", "guide"),
				List.copyOf(description.keySet()));
		assertEquals("store", description.get("name"));
		List<Map<String, Object>> services = (List<Map<String, Object>>) description.get("services");
		assertEquals(List.of(Map.of("service", "Amazon DynamoDB", "resources", List.of("AWS::DynamoDB::Table"))),
				services, "Only the component's, as no hosting is on the class path");
		assertEquals(1, ((List<Object>) description.get("configuration")).size());

		// Guide with the code that compiled
		String guide = Files.readString(output.resolve("META-INF/officecloud/description.md"));
		assertTrue(guide.contains("```java\nOfficeArchitect office = context.getOfficeArchitect();\n"
				+ "office.addOfficeManagedObjectSource(\"ORDERS\""), "Outdented: " + guide);
		assertTrue(guide.contains("```yaml\nlist:\n  class: net.officefloor.cloud.maven.example.ListOrders\n```"),
				"Path holding {id}: " + guide);
		assertTrue(guide.contains("```json\n{ \"order-1\": { \"status\": \"paid\" } }\n```"), "Whole file: " + guide);
		assertFalse(guide.contains("SNIPPET"), "Markers left out: " + guide);
		assertFalse(guide.contains("%{snippet"), guide);
	}

	@Test
	public void completesAgain(@TempDir Path written, @TempDir Path output) throws Exception {
		mojo(written(written, null, null), output).execute();
		mojo(written, output).execute(); // as a build again finds the completed copy in its classes
		assertTrue(Files.readString(output.resolve(DescriptionMojo.DESCRIPTION_ENTRY)).contains("Amazon DynamoDB"));
	}

	@Test
	public void noDescription(@TempDir Path written, @TempDir Path output) {
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written, output).execute());
		assertTrue(failure.getMessage().contains("describes itself for the AI"), failure.getMessage());
	}

	@Test
	public void servicesNotWritten(@TempDir Path written, @TempDir Path output) throws Exception {
		String description = Files.readString(EXAMPLE.resolve("description.json")).replace("\"guide\"",
				"\"services\": [], \"guide\"");
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, description, null), output).execute());
		assertTrue(failure.getMessage().contains("services is written by the build"), failure.getMessage());
	}

	private static String withPlugIn(String entries) throws Exception {
		return Files.readString(EXAMPLE.resolve("description.json")).replace("\"guide\"", entries + ", \"guide\"");
	}

	private static MojoFailureException fails(Path written, Path output, String description) {
		return assertThrows(MojoFailureException.class,
				() -> mojo(written(written, description, null), output).execute());
	}

	@Test
	@SuppressWarnings("unchecked")
	public void installerNeedsWritten(@TempDir Path written, @TempDir Path output) throws Exception {
		mojo(written(written, withPlugIn(
				"\"installer\": \"net.officefloor.cloud.maven.example.StoreInstaller\", \"kind\": \"storage\""), null),
				output).execute();
		Map<String, Object> description = new ObjectMapper()
				.readValue(output.resolve(DescriptionMojo.DESCRIPTION_ENTRY).toFile(), Map.class);
		assertEquals("net.officefloor.cloud.maven.example.StoreInstaller", description.get("installer"));
		assertEquals("storage", description.get("kind"));
		List<Map<String, Object>> needs = (List<Map<String, Object>>) description.get("needs");
		assertEquals(List.of("table", "api-key"), needs.stream().map((need) -> need.get("id")).toList(),
				"In the order to ask");
		assertEquals("store.table", needs.get(0).get("property"));
		assertEquals("secret", needs.get(1).get("kind"));
		assertEquals(List.of("store.api_key"), needs.get(1).get("secrets"));
	}

	@Test
	public void needsNotWritten(@TempDir Path written, @TempDir Path output) throws Exception {
		assertTrue(fails(written, output, withPlugIn("\"needs\": []")).getMessage()
				.contains("needs is written by the build, from the installer"));
	}

	@Test
	public void installerNotInComponent(@TempDir Path written, @TempDir Path output) throws Exception {
		assertTrue(fails(written, output, withPlugIn("\"installer\": \"net.officefloor.cloud.maven.example.Missing\""))
				.getMessage().contains("is not in the component"));
	}

	@Test
	public void installerMustInstall(@TempDir Path written, @TempDir Path output) throws Exception {
		assertTrue(fails(written, output, withPlugIn("\"installer\": \"net.officefloor.cloud.maven.example.ListOrders\""))
				.getMessage().contains("must implement net.officefloor.cloud.cloudformation.ComponentInstaller"));
	}

	@Test
	public void invalidKind(@TempDir Path written, @TempDir Path output) throws Exception {
		assertTrue(fails(written, output, withPlugIn("\"kind\": \"Sign In\"")).getMessage()
				.contains("kind must be lower case"));
	}

	@Test
	public void requiresOnlyDependedComponents(@TempDir Path written, @TempDir Path output) throws Exception {
		String message = fails(written, output, withPlugIn("\"requires\": [\"cognito\"]")).getMessage();
		assertTrue(message.contains("requires cognito, which is not a component the jar depends on"), message);
		DescriptionMojo.checkRequires(Map.of("requires", List.of("cognito")), Set.of("cognito", "key-value-store"));
		assertTrue(fails(written, output, withPlugIn("\"requires\": [\"store\"]")).getMessage()
				.contains("requires must name each other component once"), "Not itself");
		assertTrue(fails(written, output, withPlugIn("\"requires\": \"cognito\"")).getMessage()
				.contains("requires must list"));
	}

	@Test
	public void invalidName(@TempDir Path written, @TempDir Path output) throws Exception {
		String description = Files.readString(EXAMPLE.resolve("description.json")).replace("\"store\"",
				"\"Store Things\"");
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, description, null), output).execute());
		assertTrue(failure.getMessage().contains("name must be lower case"), failure.getMessage());
	}

	@Test
	public void missingSnippet(@TempDir Path written, @TempDir Path output) throws Exception {
		String guide = Files.readString(EXAMPLE.resolve("description.md")).replace("id=store", "id=missing");
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, null, guide), output).execute());
		assertTrue(failure.getMessage().contains("START SNIPPET: missing"), failure.getMessage());
	}

	@Test
	public void missingFile(@TempDir Path written, @TempDir Path output) throws Exception {
		String guide = Files.readString(EXAMPLE.resolve("description.md")).replace("StoreApplication.java",
				"Missing.java");
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, null, guide), output).execute());
		assertTrue(failure.getMessage().contains("Missing.java, which does not exist"), failure.getMessage());
	}

	@Test
	public void noExampleApplication(@TempDir Path written, @TempDir Path output) throws Exception {
		String guide = "# Store\n\n%{snippet|file=src/test/resources/example/seed.json}\n";
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, null, guide), output).execute());
		assertTrue(failure.getMessage().contains("shows no example application"), failure.getMessage());
	}

	@Test
	public void snippetOnItsOwnLine(@TempDir Path written, @TempDir Path output) throws Exception {
		String guide = "Use %{snippet|file=src/test/resources/example/seed.json} here\n";
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, null, guide), output).execute());
		assertTrue(failure.getMessage().contains("must hold only %{snippet"), failure.getMessage());
	}

	@Test
	public void includesShared(@TempDir Path written, @TempDir Path output) throws Exception {
		String guide = Files.readString(EXAMPLE.resolve("description.md"))
				+ "\n%{include|resource=example/shared/store.md}\n\nAfter.\n";
		mojo(written(written, null, guide), output).execute();
		String completed = Files.readString(output.resolve("META-INF/officecloud/description.md"));
		assertTrue(completed.contains("\n## Shared by every store\n\nKeep each order for seven years.\n\nAfter.\n"),
				completed);
		assertFalse(completed.contains("%{include"), completed);
	}

	@Test
	public void includeNotOnClassPath(@TempDir Path written, @TempDir Path output) throws Exception {
		String guide = Files.readString(EXAMPLE.resolve("description.md")) + "\n%{include|resource=missing.md}\n";
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, null, guide), output).execute());
		assertTrue(failure.getMessage().contains("missing.md, which is not on the class path"), failure.getMessage());
	}

	@Test
	public void includeOnItsOwnLine(@TempDir Path written, @TempDir Path output) throws Exception {
		String guide = Files.readString(EXAMPLE.resolve("description.md"))
				+ "\nSee %{include|resource=example/shared/store.md}\n";
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, null, guide), output).execute());
		assertTrue(failure.getMessage().contains("must hold only %{include"), failure.getMessage());
	}

	@Test
	public void includeOnlyMarkdown(@TempDir Path written, @TempDir Path output) throws Exception {
		String guide = Files.readString(EXAMPLE.resolve("description.md"))
				+ "\n%{include|resource=example/seed.json}\n";
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(written(written, null, guide), output).execute());
		assertTrue(failure.getMessage().contains("which is not markdown"), failure.getMessage());
	}

	@Test
	public void unknownService() {
		IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> AwsServices
				.of("{\"Resources\":{\"Thing\":{\"Type\":\"AWS::Unknown::Thing\"}}}"));
		assertTrue(failure.getMessage().contains("AWS::Unknown::Thing"), failure.getMessage());
	}

	@Test
	public void servicesFromActionsSecretsAndRules() {
		List<Map<String, Object>> services = AwsServices.of("{\"Statements\":[{\"Action\":[\"ses:SendEmail\"]}],"
				+ "\"Secrets\":[{\"Name\":\"key\"}],\"Parts\":{\"web-acl\":{}}}");
		assertEquals(List.of(Map.of("service", "AWS Systems Manager Parameter Store", "resources", List.of()),
				Map.of("service", "AWS WAF", "resources", List.of()),
				Map.of("service", "Amazon SES", "resources", List.of())), services);
	}

}
