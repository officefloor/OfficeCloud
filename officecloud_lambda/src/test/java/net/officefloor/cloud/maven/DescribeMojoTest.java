package net.officefloor.cloud.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.apache.maven.plugin.MojoFailureException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.cloud.cloudformation.ApplicationAssembly;
import net.officefloor.cloud.cloudformation.ComponentDefinition;

/**
 * Tests the <code>describe</code> goal of OfficeCloud's Maven plugin writing an
 * OfficeFloor application's definition, compiled in its own class loader as a
 * build does. Here, as an application is hosted on Lambda, and the plugin is
 * built before the components it describes.
 *
 * @author Daniel Sagenschneider
 */
public class DescribeMojoTest {

	@BeforeAll
	public static void activate() {
		System.setProperty(DescribedApplication.ACTIVE_PROPERTY, "true"); // passed on to the describing JVM
	}

	@AfterAll
	public static void deactivate() {
		System.clearProperty(DescribedApplication.ACTIVE_PROPERTY);
	}

	/**
	 * Class path of the tests, standing in for the application's.
	 */
	private static List<String> classPath() {
		String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
		return Arrays.asList(classPath.split(File.pathSeparator));
	}

	private static DescribeMojo mojo(Path output, Map<String, String> properties) {
		DescribeMojo mojo = new DescribeMojo();
		mojo.artifactId = "Orders_Service";
		mojo.outputDirectory = output.toFile();
		mojo.classpathElements = classPath();
		mojo.properties = properties;
		return mojo;
	}

	@Test
	public void writesDefinitionIntoBuiltClasses(@TempDir Path output) throws Exception {
		mojo(output, Map.of("officecloud.lambda.name", "orders")).execute();
		Path file = output.resolve(ComponentDefinition.JAR_ENTRY);
		assertTrue(Files.isRegularFile(file), "Carried in the jar");
		String json = Files.readString(file);
		assertTrue(json.contains("\"Component\":\"orders-service\""), json);
		assertTrue(json.contains("\"FunctionOrders\""), "Hosting described");
		assertTrue(json.contains("\"TableOrders\""), "Table described");
		assertTrue(!json.contains("\"Distribution\""), "Shared parts worked out when put together");

		// The key command puts it together
		ApplicationAssembly assembly = new ApplicationAssembly(List.of(ComponentDefinition.read(json)));
		assertTrue(assembly.getTemplate().getResources().containsKey("Distribution"));
		assertTrue(assembly.getTemplate().toJson().contains("dynamodb:GetItem"), "Role holds the table's access");
	}

	@Test
	public void functionNamedAfterComponent(@TempDir Path output) throws Exception {
		mojo(output, null).execute();
		String json = Files.readString(output.resolve(ComponentDefinition.JAR_ENTRY));
		assertTrue(json.contains("\"FunctionOrdersService\""), "Two components never both default to app");
	}

	@Test
	public void compileProblemReported(@TempDir Path output) {
		MojoFailureException failure = assertThrows(MojoFailureException.class,
				() -> mojo(output, Map.of("officecloud.lambda.name", "Has Spaces")).execute());
		assertTrue(failure.getMessage().contains("Failed to describe orders-service"), failure.getMessage());
		assertTrue(failure.getMessage().contains("officecloud.lambda.name"), failure.getMessage());
	}

	@Test
	public void defaultComponentName() {
		assertEquals("orders-service", DescribeMojo.defaultComponent("Orders_Service"));
		assertEquals("app", DescribeMojo.defaultComponent("___"));
		assertEquals("app-2fa", DescribeMojo.defaultComponent("2FA"));
	}

}
