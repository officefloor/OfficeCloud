package net.officefloor.cloud.maven;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import net.officefloor.cloud.cloudformation.ApplicationAssembly;
import net.officefloor.cloud.cloudformation.ComponentDefinition;

/**
 * <p>
 * The key command: puts the application together from the definitions of its
 * components, and writes the stacks to deploy with their manifest.
 * <p>
 * Each component is a folder of the repository, holding its built definition,
 * or a built jar carrying the definition of its version. Shared limits passed,
 * such as too many WAF rules for the CloudFront plan, fail here, naming the
 * components.
 *
 * @author Daniel Sagenschneider
 */
@Mojo(name = "assemble", threadSafe = true, requiresProject = false)
public class AssembleMojo extends AbstractMojo {

	/**
	 * The components: folders, relative to the project, or built jars.
	 */
	@Parameter(property = "officecloud.components", required = true)
	List<File> components;

	/**
	 * Environment the application is put together for.
	 */
	@Parameter(property = "officecloud.environment", defaultValue = "production")
	String environment;

	/**
	 * Directory to write the stacks and manifest to. Defaults to
	 * <code>target/officecloud/&lt;environment&gt;</code>.
	 */
	@Parameter(property = "officecloud.outputDirectory")
	File outputDirectory;

	/**
	 * Directory of the project, which component folders are relative to.
	 */
	@Parameter(defaultValue = "${project.basedir}", readonly = true)
	File baseDirectory;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		if (!this.environment.matches("[a-z][a-z0-9-]{0,19}")) {
			throw new MojoFailureException(
					"Environment must be lower case letters, digits and hyphens, starting with a letter: " + this.environment);
		}
		Path base = (this.baseDirectory != null) ? this.baseDirectory.toPath() : Path.of("").toAbsolutePath();

		// Each component's definition
		List<ComponentDefinition> definitions = new ArrayList<>();
		for (File component : this.components) {
			Path location = component.isAbsolute() ? component.toPath() : base.resolve(component.toPath());
			try {
				ComponentDefinition definition = ComponentDefinition.find(location);
				getLog().info("Component " + definition.getComponent() + " from " + location);
				definitions.add(definition);
			} catch (Exception ex) {
				throw new MojoFailureException(ex.getMessage(), ex);
			}
		}

		// Put together, with the shared parts worked out and checked
		ApplicationAssembly assembly;
		try {
			assembly = new ApplicationAssembly(definitions);
		} catch (IllegalStateException | IllegalArgumentException ex) {
			throw new MojoFailureException(ex.getMessage(), ex);
		}

		// Stacks and manifest for the deployer
		Path output = (this.outputDirectory != null) ? this.outputDirectory.toPath()
				: base.resolve("target").resolve("officecloud").resolve(this.environment);
		try {
			for (Path file : assembly.write(output)) {
				getLog().info("Wrote " + file);
			}
		} catch (Exception ex) {
			throw new MojoExecutionException("Failed to write the deployment to " + output, ex);
		}
	}

}
