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
import java.util.Map;
import java.util.Set;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import net.officefloor.cloud.cloudformation.AwsDeployment;

/**
 * <p>
 * Completes and checks a component's description for the AI, carried in its
 * jar, so a component can not be built without one.
 * <p>
 * The component writes <code>META-INF/officecloud/description.json</code>, the
 * facts for listing, and <code>description.md</code>, the guide, in
 * <code>src/main/resources</code>. This checks the facts, puts the guide's
 * snippets in from the component's own sources, and works out the AWS services
 * the component uses by compiling the guide's example applications, as an
 * application's build does. The examples are test sources, so Maven has
 * compiled them, and the guide only shows code that compiles.
 *
 * @author Daniel Sagenschneider
 */
@Mojo(name = "description", defaultPhase = LifecyclePhase.PROCESS_TEST_CLASSES, threadSafe = true, requiresDependencyResolution = ResolutionScope.TEST)
public class DescriptionMojo extends AbstractMojo {

	/**
	 * Entry of the description in the jar.
	 */
	public static final String DESCRIPTION_ENTRY = "META-INF/officecloud/description.json";

	/**
	 * Name of the guide, beside the description.
	 */
	public static final String GUIDE = "description.md";

	/**
	 * Class of an application's back end, as the template's
	 * <code>Application</code> is.
	 */
	private static final String APPLICATION_CLASS = "net.officefloor.woof.WoofExtensionServiceFactory";

	/**
	 * What a description holds, as written.
	 */
	private static final Set<String> WRITTEN = Set.of("name", "summary", "useWhen", "configuration", "guide",
			"installer", "requires", "kind");

	/**
	 * What the build writes into a description, never written by hand.
	 */
	private static final Set<String> BUILT = Set.of("services", "needs");

	/**
	 * Interface an installer implements.
	 */
	private static final String INSTALLER_INTERFACE = "net.officefloor.cloud.cloudformation.ComponentInstaller";

	private static final ObjectMapper mapper = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT)
			.build();

	/**
	 * Folder of the component, which the guide's snippets are relative to.
	 */
	@Parameter(defaultValue = "${project.basedir}", readonly = true)
	File basedir;

	/**
	 * Folder of the description and guide, as written.
	 */
	@Parameter(defaultValue = "${project.basedir}/src/main/resources/META-INF/officecloud")
	File descriptionDirectory;

	/**
	 * Resources of the example applications, such as their API paths in
	 * <code>officefloor/rest</code>. On the class path only while compiling the
	 * examples, so the component's own tests never load them.
	 */
	@Parameter(defaultValue = "${project.basedir}/src/test/example")
	File exampleResources;

	/**
	 * Built classes, where the description is completed, so it is in the jar.
	 */
	@Parameter(defaultValue = "${project.build.outputDirectory}", readonly = true)
	File outputDirectory;

	/**
	 * Built test classes, holding the compiled examples.
	 */
	@Parameter(defaultValue = "${project.build.testOutputDirectory}", readonly = true)
	File testOutputDirectory;

	/**
	 * Source folders.
	 */
	@Parameter(defaultValue = "${project.compileSourceRoots}", readonly = true)
	List<String> compileSourceRoots;

	/**
	 * Test source folders, holding the examples.
	 */
	@Parameter(defaultValue = "${project.testCompileSourceRoots}", readonly = true)
	List<String> testCompileSourceRoots;

	/**
	 * Run time class path of the component, holding the jars it depends on, so
	 * the components it requires.
	 */
	@Parameter(defaultValue = "${project.runtimeClasspathElements}", readonly = true)
	List<String> runtimeClasspathElements;

	/**
	 * Test class path, which the examples compile with.
	 */
	@Parameter(defaultValue = "${project.testClasspathElements}", readonly = true)
	List<String> testClasspathElements;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		Path folder = this.basedir.toPath();
		Path writtenFile = this.descriptionDirectory.toPath().resolve("description.json");
		Path writtenGuide = this.descriptionDirectory.toPath().resolve(GUIDE);
		Path descriptionFile = this.outputDirectory.toPath().resolve(DESCRIPTION_ENTRY);
		Path guideFile = descriptionFile.resolveSibling(GUIDE);

		// The facts, as written
		if (!Files.isRegularFile(writtenFile)) {
			throw new MojoFailureException("A component describes itself for the AI. Write src/main/resources/"
					+ DESCRIPTION_ENTRY + " and " + GUIDE + " beside it");
		}
		Map<String, Object> description;
		try {
			description = mapper.readValue(Files.readString(writtenFile, StandardCharsets.UTF_8),
					new TypeReference<LinkedHashMap<String, Object>>() {
					});
		} catch (Exception ex) {
			throw new MojoFailureException(DESCRIPTION_ENTRY + " is not valid JSON: " + ex.getMessage());
		}
		String name;
		try {
			name = check(description);
		} catch (IllegalArgumentException ex) {
			throw new MojoFailureException(DESCRIPTION_ENTRY + ": " + ex.getMessage());
		}

		// The components it requires, each a dependency of its jar
		try {
			checkRequires(description, this.dependedComponents());
		} catch (IllegalArgumentException ex) {
			throw new MojoFailureException(DESCRIPTION_ENTRY + ": " + ex.getMessage());
		}

		// The needs, from its installer's own code
		List<Map<String, Object>> needs = null;
		if (description.containsKey("installer")) {
			try (URLClassLoader loader = this.testClassLoader()) {
				needs = needs(loader, (String) description.get("installer"));
			} catch (IllegalArgumentException ex) {
				throw new MojoFailureException(DESCRIPTION_ENTRY + ": " + ex.getMessage());
			} catch (Exception ex) {
				throw new MojoExecutionException("Failed to obtain the installer's needs: " + ex.getMessage(), ex);
			}
		}

		// The guide, with its snippets and the shared files it includes
		if (!Files.isRegularFile(writtenGuide)) {
			throw new MojoFailureException("No guide. Write src/main/resources/META-INF/officecloud/" + GUIDE);
		}
		GuideSnippets guide;
		try (URLClassLoader classPath = this.testClassLoader()) {
			guide = GuideSnippets.expand(Files.readString(writtenGuide, StandardCharsets.UTF_8), folder, classPath);
		} catch (IllegalArgumentException ex) {
			throw new MojoFailureException(GUIDE + ": " + ex.getMessage());
		} catch (Exception ex) {
			throw new MojoExecutionException("Failed to read the guide's snippets", ex);
		}

		// The examples, which Maven compiled
		List<String> applications = new ArrayList<>();
		try (URLClassLoader loader = this.testClassLoader()) {
			Class<?> applicationClass = loadOrNull(loader, APPLICATION_CLASS);
			for (String file : guide.getFiles()) {
				if (!file.endsWith(".java")) {
					continue;
				}
				String className = this.className(folder.resolve(file).normalize());
				if (className == null) {
					throw new MojoFailureException(GUIDE + " shows " + file
							+ ", which is not in the component's sources, so is not compiled");
				}
				Class<?> example = loadOrNull(loader, className);
				if (example == null) {
					throw new MojoFailureException(GUIDE + " shows " + file + ", which is not compiled");
				}
				if ((applicationClass != null) && applicationClass.isAssignableFrom(example)
						&& !applications.contains(className)) {
					applications.add(className);
				}
			}
		} catch (MojoFailureException ex) {
			throw ex;
		} catch (Exception ex) {
			throw new MojoExecutionException("Failed to load the guide's examples", ex);
		}
		if (applications.isEmpty()) {
			throw new MojoFailureException(GUIDE
					+ " shows no example application. Show one, an application's back end as the template's Application is, implementing "
					+ APPLICATION_CLASS + ", so the AWS services the component uses are known");
		}

		// The services, from compiling the examples as an application's build does
		List<Map<String, Object>> services;
		try {
			services = AwsServices.of(this.describeExamples(name, applications));
		} catch (MojoFailureException ex) {
			throw ex;
		} catch (IllegalArgumentException ex) {
			throw new MojoFailureException(ex.getMessage());
		} catch (Exception ex) {
			throw new MojoExecutionException("Failed to describe the guide's examples: " + ex.getMessage(), ex);
		}

		// Completed, into the jar
		Map<String, Object> completed = new LinkedHashMap<>();
		completed.put("name", name);
		completed.put("summary", description.get("summary"));
		completed.put("useWhen", description.get("useWhen"));
		completed.put("services", services);
		completed.put("configuration", description.getOrDefault("configuration", List.of()));
		for (String plugIn : List.of("installer", "requires", "kind")) {
			if (description.containsKey(plugIn)) {
				completed.put(plugIn, description.get(plugIn));
			}
		}
		if (needs != null) {
			completed.put("needs", needs);
		}
		completed.put("guide", GUIDE);
		try {
			Files.createDirectories(descriptionFile.getParent());
			write(descriptionFile, mapper.writeValueAsString(completed) + "\n");
			write(guideFile, guide.getGuide());
		} catch (Exception ex) {
			throw new MojoExecutionException("Failed to write the description", ex);
		}
		getLog().info("Described component " + name + " for the AI, using "
				+ String.join(", ", services.stream().map((service) -> (String) service.get("service")).toList()));
	}

	/**
	 * Checks a description, as written.
	 *
	 * @param description Description.
	 * @return Name of the component.
	 * @throws IllegalArgumentException If not valid, saying why.
	 */
	@SuppressWarnings("unchecked")
	static String check(Map<String, Object> description) throws IllegalArgumentException {
		for (String built : BUILT) {
			if (description.containsKey(built)) {
				throw new IllegalArgumentException(built + " is written by the build, from "
						+ ("services".equals(built) ? "the guide's examples" : "the installer") + ". Remove it");
			}
		}
		for (String key : description.keySet()) {
			if (!WRITTEN.contains(key)) {
				throw new IllegalArgumentException("Unknown entry " + key + ". A description holds " + WRITTEN);
			}
		}
		String name = text(description, "name");
		if (!name.matches("[a-z][a-z0-9-]{0,39}")) {
			throw new IllegalArgumentException(
					"name must be lower case letters, digits and hyphens, starting with a letter, up to 40 long");
		}
		text(description, "summary");
		text(description, "useWhen");
		if (!GUIDE.equals(description.get("guide"))) {
			throw new IllegalArgumentException("guide must be " + GUIDE);
		}
		Object configuration = description.getOrDefault("configuration", List.of());
		if (!(configuration instanceof List)) {
			throw new IllegalArgumentException("configuration must be a list");
		}
		for (Object item : (List<Object>) configuration) {
			if (!(item instanceof Map) || !((Map<String, Object>) item).keySet().equals(Set.of("property", "description"))) {
				throw new IllegalArgumentException("Each configuration must hold only property and description");
			}
			text((Map<String, Object>) item, "property");
			text((Map<String, Object>) item, "description");
		}
		if (description.containsKey("installer")
				&& !text(description, "installer").matches("([a-zA-Z_$][a-zA-Z0-9_$]*\\.)+[a-zA-Z_$][a-zA-Z0-9_$]*")) {
			throw new IllegalArgumentException("installer must name its class in full");
		}
		if (description.containsKey("kind") && !text(description, "kind").matches("[a-z][a-z0-9-]{0,39}")) {
			throw new IllegalArgumentException("kind must be lower case letters, digits and hyphens, such as sign-in");
		}
		Object requires = description.getOrDefault("requires", List.of());
		if (!(requires instanceof List) || ((List<Object>) requires).stream()
				.anyMatch((item) -> !(item instanceof String) || !((String) item).matches("[a-z][a-z0-9-]{0,39}"))) {
			throw new IllegalArgumentException("requires must list the names of components");
		}
		if (((List<Object>) requires).contains(name)
				|| Set.copyOf((List<Object>) requires).size() != ((List<Object>) requires).size()) {
			throw new IllegalArgumentException("requires must name each other component once");
		}
		return name;
	}

	/**
	 * Checks each component required is a component the jar depends on, so the
	 * description and the dependencies never differ.
	 *
	 * @param description Description, as written.
	 * @param depended    Names of the components the jar depends on.
	 * @throws IllegalArgumentException If one is not.
	 */
	@SuppressWarnings("unchecked")
	static void checkRequires(Map<String, Object> description, Set<String> depended) throws IllegalArgumentException {
		for (Object required : (List<Object>) description.getOrDefault("requires", List.of())) {
			if (!depended.contains(required)) {
				throw new IllegalArgumentException("requires " + required
						+ ", which is not a component the jar depends on. Add its dependency to pom.xml, or remove it. Depends on "
						+ (depended.isEmpty() ? "no component" : new java.util.TreeSet<>(depended)));
			}
		}
	}

	/**
	 * Obtains the names of the components on the run time class path, other
	 * than this one.
	 */
	private Set<String> dependedComponents() throws MojoExecutionException {
		Set<String> names = new java.util.HashSet<>();
		Path own = this.outputDirectory.toPath().toAbsolutePath().normalize();
		for (String element : (this.runtimeClasspathElements == null) ? List.<String>of() : this.runtimeClasspathElements) {
			Path path = Path.of(element).toAbsolutePath().normalize();
			if (path.equals(own) || !Files.isRegularFile(path)) {
				continue; // its own classes, or a folder
			}
			try (java.util.zip.ZipFile jar = new java.util.zip.ZipFile(path.toFile())) {
				java.util.zip.ZipEntry entry = jar.getEntry(DESCRIPTION_ENTRY);
				if (entry != null) {
					Map<String, Object> read = mapper.readValue(jar.getInputStream(entry),
							new TypeReference<LinkedHashMap<String, Object>>() {
							});
					names.add(String.valueOf(read.get("name")));
				}
			} catch (Exception ex) {
				throw new MojoExecutionException("Failed to read " + path + ": " + ex.getMessage(), ex);
			}
		}
		return names;
	}

	/**
	 * Obtains the needs of the installer, from its own code, as data.
	 *
	 * @param loader    {@link ClassLoader} of the component.
	 * @param className Class of the installer.
	 * @return Each need, as data.
	 * @throws Exception If fails to obtain them.
	 */
	@SuppressWarnings("unchecked")
	static List<Map<String, Object>> needs(ClassLoader loader, String className) throws Exception {
		Class<?> installerType = loadOrNull(loader, INSTALLER_INTERFACE);
		Class<?> installerClass = loadOrNull(loader, className);
		if (installerClass == null) {
			throw new IllegalArgumentException("installer " + className + " is not in the component");
		}
		if ((installerType == null) || !installerType.isAssignableFrom(installerClass)) {
			throw new IllegalArgumentException("installer " + className + " must implement " + INSTALLER_INTERFACE);
		}
		Object installer;
		try {
			installer = installerClass.getConstructor().newInstance();
		} catch (NoSuchMethodException ex) {
			throw new IllegalArgumentException("installer " + className + " needs a public constructor taking nothing");
		}
		List<Map<String, Object>> needs = new ArrayList<>();
		Set<String> ids = new java.util.HashSet<>();
		for (Object need : (List<Object>) installerType.getMethod("getNeeds").invoke(installer)) {
			Map<String, Object> data = (Map<String, Object>) need.getClass().getMethod("toDescription").invoke(need);
			if (!ids.add(String.valueOf(data.get("id")))) {
				throw new IllegalArgumentException("installer " + className + " gives need " + data.get("id") + " twice");
			}
			needs.add(new LinkedHashMap<>(data));
		}
		return needs;
	}

	private static String text(Map<String, Object> map, String key) {
		Object value = map.get(key);
		if (!(value instanceof String) || ((String) value).isBlank()) {
			throw new IllegalArgumentException(key + " must be given, as text");
		}
		return (String) value;
	}

	/**
	 * Compiles the example applications together, in a JVM of their own, as an
	 * application's build does.
	 */
	private String describeExamples(String name, List<String> applications) throws Exception {
		Path services = Files.createTempDirectory("officecloud-examples-");
		try {
			Path file = services.resolve("META-INF/services/" + APPLICATION_CLASS);
			Files.createDirectories(file.getParent());
			Files.writeString(file, String.join("\n", applications) + "\n", StandardCharsets.UTF_8);
			List<String> classPath = new ArrayList<>(this.testClasspathElements);
			classPath.add(services.toString());
			if ((this.exampleResources != null) && this.exampleResources.isDirectory()) {
				classPath.add(this.exampleResources.getAbsolutePath());
			}
			return DescribeMojo.describeInOwnJvm(classPath, name, Map.of(AwsDeployment.PROPERTY_COMPONENT, name));
		} finally {
			try (var paths = Files.walk(services)) {
				paths.sorted(java.util.Comparator.reverseOrder()).forEach((path) -> path.toFile().delete());
			}
		}
	}

	/**
	 * Obtains the class of a source file.
	 *
	 * @return Class name, or <code>null</code> if not in a source folder.
	 */
	private String className(Path file) {
		List<String> roots = new ArrayList<>();
		roots.addAll(this.testCompileSourceRoots);
		roots.addAll(this.compileSourceRoots);
		for (String root : roots) {
			Path rootPath = Path.of(root).normalize();
			if (file.startsWith(rootPath)) {
				String relative = rootPath.relativize(file).toString();
				return relative.substring(0, relative.length() - ".java".length()).replace(File.separatorChar, '.');
			}
		}
		return null;
	}

	private URLClassLoader testClassLoader() throws Exception {
		List<URL> urls = new ArrayList<>();
		for (String element : this.testClasspathElements) {
			urls.add(Path.of(element).toUri().toURL());
		}
		return new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
	}

	private static Class<?> loadOrNull(ClassLoader loader, String className) {
		try {
			return Class.forName(className, false, loader);
		} catch (ClassNotFoundException | LinkageError ex) {
			return null;
		}
	}

	private static void write(Path file, String content) throws Exception {
		Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
		Files.writeString(temporary, content, StandardCharsets.UTF_8);
		Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
	}

}
