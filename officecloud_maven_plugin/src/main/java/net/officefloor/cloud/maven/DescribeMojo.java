package net.officefloor.cloud.maven;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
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

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		String name = (this.component != null) ? this.component : defaultComponent(this.artifactId);
		Map<String, String> properties = new LinkedHashMap<>();
		if (this.properties != null) {
			properties.putAll(this.properties);
		}
		properties.putIfAbsent(AwsDeployment.PROPERTY_COMPONENT, name); // modules name what they create after it

		// The application, with its own versions of OfficeFloor and OfficeCloud
		List<URL> urls = new ArrayList<>();
		try {
			for (String element : this.classpathElements) {
				urls.add(new File(element).toURI().toURL());
			}
		} catch (Exception ex) {
			throw new MojoExecutionException("Invalid class path of the application", ex);
		}

		// Compile, as OfficeFloor would on starting
		String definition;
		try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new),
				ClassLoader.getPlatformClassLoader())) {
			definition = OfficeFloorDescriber.describe(loader, name, properties);
		} catch (Exception ex) {
			throw new MojoFailureException("Failed to describe " + name + ": " + ex.getMessage(), ex);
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

}
