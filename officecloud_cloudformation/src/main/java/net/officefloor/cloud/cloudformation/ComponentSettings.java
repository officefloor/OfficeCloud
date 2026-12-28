package net.officefloor.cloud.cloudformation;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <p>
 * Where a component's settings are kept in the application: a file of its own,
 * <code>&lt;folder&gt;/&lt;component&gt;.properties</code> on the class path,
 * in <code>app/src/main/resources</code>. So each change touches only the files
 * of the components it adds, and changes made at once rarely conflict.
 * <p>
 * The folder is the start of the component's artifact, up to its first
 * underscore, such as <code>officecloud</code> for
 * <code>officecloud_cognito</code> and <code>officeauthentication</code> for
 * <code>officeauthentication_password</code>.
 * <p>
 * An installer and a need name a setting qualified by the component reading
 * it, such as <code>cognito.domain</code>, kept as <code>domain</code> in
 * <code>officecloud/cognito.properties</code>, or the password's own
 * <code>password.mfa.issuer</code>. So a plug in may set its base's settings,
 * and every name says its file.
 *
 * @author Daniel Sagenschneider
 */
public final class ComponentSettings {

	/**
	 * Valid component name.
	 */
	private static final Pattern COMPONENT = Pattern.compile("[a-z][a-z0-9-]{0,39}");

	/**
	 * Qualified name of a setting.
	 */
	private static final Pattern QUALIFIED = Pattern.compile("([a-z][a-z0-9-]{0,39})\\.([A-Za-z0-9][A-Za-z0-9._-]*)");

	/**
	 * A setting's place: the component reading it and its name in that
	 * component's file.
	 *
	 * @param component Name of the component reading it.
	 * @param property  Name of the property in its file.
	 */
	public static record Name(String component, String property) {

		/**
		 * Obtains the qualified name.
		 *
		 * @return Qualified name, such as <code>cognito.domain</code>.
		 */
		public String qualified() {
			return this.component + "." + this.property;
		}
	}

	/**
	 * Reads a qualified name.
	 *
	 * @param qualified Qualified name, such as <code>cognito.domain</code>.
	 * @return {@link Name}.
	 * @throws IllegalArgumentException If not qualified by a component.
	 */
	public static Name name(String qualified) throws IllegalArgumentException {
		Matcher matcher = (qualified == null) ? null : QUALIFIED.matcher(qualified);
		if ((matcher == null) || !matcher.matches()) {
			throw new IllegalArgumentException("A setting is named by the component reading it, such as cognito.domain, not "
					+ qualified);
		}
		return new Name(matcher.group(1), matcher.group(2));
	}

	/**
	 * Obtains the folder of a component's settings.
	 *
	 * @param artifactId Artifact of the component, such as
	 *                   <code>officecloud_cognito</code>.
	 * @return Folder, such as <code>officecloud</code>.
	 */
	public static String folder(String artifactId) {
		int underscore = artifactId.indexOf('_');
		return (underscore > 0) ? artifactId.substring(0, underscore) : artifactId;
	}

	/**
	 * Obtains the file of a component's settings, on the class path.
	 *
	 * @param folder    Folder, from {@link #folder(String)}.
	 * @param component Name of the component.
	 * @return Path of the file, such as
	 *         <code>officecloud/cognito.properties</code>.
	 * @throws IllegalArgumentException If the component's name is not valid.
	 */
	public static String file(String folder, String component) throws IllegalArgumentException {
		if ((component == null) || !COMPONENT.matcher(component).matches()) {
			throw new IllegalArgumentException("Not a component's name: " + component);
		}
		if ((folder == null) || !folder.matches("[a-z][a-z0-9-]*")) {
			throw new IllegalArgumentException("Not a folder of settings: " + folder);
		}
		return folder + "/" + component + ".properties";
	}

	/**
	 * Reads a component's settings from the class path.
	 *
	 * @param classLoader {@link ClassLoader}.
	 * @param file        File, from {@link #file(String, String)}.
	 * @return Settings, by property, empty when there is no file.
	 * @throws IllegalStateException If the file can not be read.
	 */
	public static Map<String, String> read(ClassLoader classLoader, String file) throws IllegalStateException {
		Map<String, String> settings = new LinkedHashMap<>();
		try (InputStream input = classLoader.getResourceAsStream(file)) {
			if (input == null) {
				return settings;
			}
			Properties properties = new Properties();
			properties.load(new InputStreamReader(input, StandardCharsets.UTF_8));
			for (String name : properties.stringPropertyNames()) {
				settings.put(name, properties.getProperty(name));
			}
		} catch (Exception ex) {
			throw new IllegalStateException("Failed to read the settings in " + file + ": " + ex.getMessage());
		}
		return settings;
	}

	/**
	 * All access via static methods.
	 */
	private ComponentSettings() {
	}

}
