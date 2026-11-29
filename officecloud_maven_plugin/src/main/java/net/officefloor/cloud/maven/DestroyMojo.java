package net.officefloor.cloud.maven;

import java.io.File;
import java.nio.file.Path;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import net.officefloor.cloud.deployer.AwsAccess;
import net.officefloor.cloud.deployer.Deployer;
import software.amazon.awssdk.regions.Region;

/**
 * Removes the application from the AWS account: its stacks, the secrets it
 * declared, and its uploaded code. Uses the deployment written when it was
 * deployed.
 *
 * @author Daniel Sagenschneider
 */
@Mojo(name = "destroy", threadSafe = true, requiresProject = false)
public class DestroyMojo extends AbstractMojo {

	/**
	 * Environment removed.
	 */
	@Parameter(property = "officecloud.environment", defaultValue = "production")
	String environment;

	/**
	 * Directory the deployment was written to. Defaults to
	 * <code>target/officecloud/&lt;environment&gt;</code>.
	 */
	@Parameter(property = "officecloud.outputDirectory")
	File outputDirectory;

	/**
	 * Name of the application, naming its stacks.
	 */
	@Parameter(property = "officecloud.application", required = true)
	String application;

	/**
	 * Region of the application.
	 */
	@Parameter(property = "officecloud.region", required = true)
	String region;

	/**
	 * Profile to sign in to AWS with. AWS's usual credentials when not given.
	 */
	@Parameter(property = "officecloud.profile")
	String profile;

	/**
	 * Directory of the project.
	 */
	@Parameter(defaultValue = "${project.basedir}", readonly = true)
	File baseDirectory;

	/**
	 * Reaches AWS. Given in tests, otherwise from {@link #profile}.
	 */
	AwsAccess access;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		Assembly.checkEnvironment(this.environment);
		Path base = (this.baseDirectory != null) ? this.baseDirectory.toPath() : Path.of("").toAbsolutePath();
		Path deployment = (this.outputDirectory != null) ? this.outputDirectory.toPath()
				: Assembly.defaultDirectory(base, this.environment);
		try {
			Deployer.Configuration configuration = new Deployer.Configuration(deployment, this.application,
					Region.of(this.region), (this.access != null) ? this.access : AwsAccess.aws(this.profile))
					.progress(getLog()::info);
			new Deployer(configuration).destroy();
		} catch (IllegalStateException | IllegalArgumentException ex) {
			throw new MojoFailureException(ex.getMessage(), ex);
		} catch (Exception ex) {
			throw new MojoExecutionException("Failed to remove " + this.application + ": " + ex.getMessage(), ex);
		}
	}

}
