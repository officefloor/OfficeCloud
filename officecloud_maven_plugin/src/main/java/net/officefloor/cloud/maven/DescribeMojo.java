package net.officefloor.cloud.maven;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.ComponentDefinition;

/**
 * <p>
 * Writes an OfficeFloor application's component definition into its built
 * classes, so its jar carries the infrastructure of its own version.
 * <p>
 * Compiles the application as OfficeFloor would on starting, so each module
 * describes what it needs, as in tests. Nothing is opened and AWS is never
 * called.
 *
 * @author Daniel Sagenschneider
 */
@Mojo(name = "describe", defaultPhase = LifecyclePhase.PROCESS_CLASSES, threadSafe = true, requiresDependencyResolution = ResolutionScope.RUNTIME)
public class DescribeMojo extends AbstractMojo {

	/**
	 * Name of the component. Defaults to the artifact id, in lower case with
	 * hyphens.
	 */
	@Parameter(property = "officecloud.component")
	String component;

	/**
	 * OfficeFloor properties to compile with, such as
	 * <code>officecloud.lambda.name</code>.
	 */
	@Parameter
	Map<String, String> properties;

	/**
	 * Artifact id, for the default component name.
	 */
	@Parameter(defaultValue = "${project.artifactId}", readonly = true)
	String artifactId;

	/**
	 * Built classes, where the definition is written, so it is in the jar.
	 */
	@Parameter(defaultValue = "${project.build.outputDirectory}", readonly = true)
	File outputDirectory;

	/**
	 * Run time class path of the application.
	 */
	@Parameter(defaultValue = "${project.runtimeClasspathElements}", readonly = true)
	List<String> classpathElements;

	/**
	 * Obtains the default component name from an artifact id.
	 *
	 * @param artifactId Artifact id, such as <code>Orders_Service</code>.
	 * @return Component name, such as <code>orders-service</code>.
	 */
	static String defaultComponent(String artifactId) {
		String name = artifactId.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
		if (name.isEmpty() || !Character.isLetter(name.charAt(0))) {
			name = "app" + (name.isEmpty() ? "" : "-" + name);
		}
		return (name.length() > 40) ? name.substring(0, 40).replaceAll("-+$", "") : name;
	}

	/**
	 * Describes an application for another plugin's goal, such as OfficeBuild's
	 * <code>describe</code>, so OfficeCloud's describing runs at the OfficeCloud
	 * version that plugin was built with.
	 *
	 * @param component         Name of the component. <code>null</code> for the
	 *                          default from the artifact id.
	 * @param properties        OfficeFloor properties to compile with. May be
	 *                          <code>null</code>.
	 * @param artifactId        Artifact id, for the default component name.
	 * @param outputDirectory   Built classes, where the definition is written.
	 * @param classpathElements Run time class path of the application.
	 * @param log               Log of the goal.
	 * @throws MojoExecutionException If fails to run.
	 * @throws MojoFailureException   If the application fails to compile.
	 */
	public static void describe(String component, Map<String, String> properties, String artifactId,
			File outputDirectory, List<String> classpathElements, Log log)
			throws MojoExecutionException, MojoFailureException {
		DescribeMojo mojo = new DescribeMojo();
		mojo.component = component;
		mojo.properties = properties;
		mojo.artifactId = artifactId;
		mojo.outputDirectory = outputDirectory;
		mojo.classpathElements = classpathElements;
		mojo.setLog(log);
		mojo.execute();
	}

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		String name = (this.component != null) ? this.component : defaultComponent(this.artifactId);
		Map<String, String> properties = new LinkedHashMap<>();
		if (this.properties != null) {
			properties.putAll(this.properties);
		}
		properties.putIfAbsent(AwsDeployment.PROPERTY_COMPONENT, name); // modules name what they create after it

		// Compile, as OfficeFloor would on starting, in a JVM of its own with the
		// application's class path and its own versions of OfficeFloor and
		// OfficeCloud
		String definition;
		try {
			definition = describeInOwnJvm(this.classpathElements, name, properties);
		} catch (MojoFailureException ex) {
			throw ex;
		} catch (Exception ex) {
			throw new MojoExecutionException("Failed to describe " + name + ": " + ex.getMessage(), ex);
		}

		// Into the built classes, so the jar carries it, written whole
		Path file = this.outputDirectory.toPath().resolve(ComponentDefinition.JAR_ENTRY);
		try {
			Files.createDirectories(file.getParent());
			Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temporary, definition, StandardCharsets.UTF_8);
			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (Exception ex) {
			throw new MojoExecutionException("Failed to write " + file, ex);
		}
		getLog().info("Described component " + name + " in " + file);
	}

	/**
	 * Describes an application in a JVM of its own.
	 *
	 * @param classpathElements Class path of the application.
	 * @param name              Name of the component.
	 * @param properties        OfficeFloor properties to compile with.
	 * @return Definition, as JSON.
	 * @throws Exception If fails to describe.
	 */
	static String describeInOwnJvm(List<String> classpathElements, String name, Map<String, String> properties)
			throws Exception {
		List<String> classPath = new ArrayList<>(classpathElements);
		classPath.add(Path.of(OfficeFloorDescriber.class.getProtectionDomain().getCodeSource().getLocation().toURI())
				.toString());
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
		for (String property : System.getProperties().stringPropertyNames()) {
			if (property.startsWith("officecloud.")) {
				command.add("-D" + property + "=" + System.getProperty(property)); // settings given to the build
			}
		}
		command.add("-cp");
		command.add(String.join(File.pathSeparator, classPath));
		command.add(OfficeFloorDescriber.class.getName());
		command.add(name);
		Path definitionFile = Files.createTempFile("officecloud-definition-", ".json");
		Path log = Files.createTempFile("officecloud-describe-", ".log");
		try {
			command.add(definitionFile.toString());
			for (Map.Entry<String, String> property : properties.entrySet()) {
				command.add(property.getKey() + "=" + property.getValue());
			}
			int exit = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start()
					.waitFor();
			if (exit != 0) {
				throw new MojoFailureException("Failed to describe " + name + ": " + Files.readString(log).trim());
			}
			return Files.readString(definitionFile, StandardCharsets.UTF_8);
		} finally {
			Files.deleteIfExists(definitionFile);
			Files.deleteIfExists(log);
		}
	}

}
