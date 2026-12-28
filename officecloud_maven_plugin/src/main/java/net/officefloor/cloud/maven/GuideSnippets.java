package net.officefloor.cloud.maven;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.maven.doxia.macro.snippet.SnippetReader;

/**
 * <p>
 * Puts snippets of a component's own sources into its guide, as OfficeFloor's
 * tutorials do, so the guide shows code that compiles.
 * <p>
 * A line holding only
 * <code>%{snippet|id=signin|file=src/test/java/.../SignInApplication.java}</code>
 * becomes a fenced block of the lines between <code>START SNIPPET: signin</code>
 * and <code>END SNIPPET: signin</code>, read by Doxia's {@link SnippetReader}.
 * Without an <code>id</code>, the whole file is taken. The file is relative to
 * the component's folder.
 * <p>
 * A line holding only <code>%{include|resource=META-INF/.../shared.md}</code>
 * becomes the text of that file, found on the component's class path, such as
 * in a dependency. So a guide shared by several components, such as what every
 * sign in provider needs, is written once and is whole in each guide.
 *
 * @author Daniel Sagenschneider
 */
public class GuideSnippets {

	/**
	 * A line including a shared file from the class path.
	 */
	private static final Pattern INCLUDE = Pattern.compile("^\\s*%\\{include\\|resource=([^|}]+)\\}\\s*$");

	/**
	 * A line naming a snippet.
	 */
	private static final Pattern SNIPPET = Pattern.compile("^\\s*%\\{snippet((?:\\|[^|]*)*)\\}\\s*$"); // file may hold {id}

	/**
	 * Languages of the fenced blocks, by file extension.
	 */
	private static final Map<String, String> LANGUAGES = Map.of("java", "java", "yml", "yaml", "yaml", "yaml",
			"xml", "xml", "json", "json", "ts", "typescript", "tsx", "tsx", "properties", "properties");

	/**
	 * Guide with its snippets put in.
	 */
	private final String guide;

	/**
	 * Files snippets were taken from, relative to the component's folder.
	 */
	private final List<String> files;

	/**
	 * Puts the snippets into a guide.
	 *
	 * @param guide  Guide, as written.
	 * @param folder Folder of the component.
	 * @return {@link GuideSnippets}.
	 * @throws IllegalArgumentException If a snippet is not valid or not found,
	 *                                  saying which.
	 * @throws IOException              If fails to read a file.
	 */
	public static GuideSnippets expand(String guide, Path folder) throws IllegalArgumentException, IOException {
		return expand(guide, folder, null);
	}

	/**
	 * Puts the snippets and the included files into a guide.
	 *
	 * @param guide     Guide, as written.
	 * @param folder    Folder of the component.
	 * @param classPath {@link ClassLoader} of the component's class path, for
	 *                  the files it includes. May be <code>null</code> if it
	 *                  includes none.
	 * @return {@link GuideSnippets}.
	 * @throws IllegalArgumentException If a snippet or included file is not
	 *                                  valid or not found, saying which.
	 * @throws IOException              If fails to read a file.
	 */
	public static GuideSnippets expand(String guide, Path folder, ClassLoader classPath)
			throws IllegalArgumentException, IOException {
		StringBuilder expanded = new StringBuilder();
		List<String> files = new ArrayList<>();
		int lineNumber = 0;
		for (String line : guide.split("\n", -1)) {
			lineNumber++;
			if (lineNumber > 1) {
				expanded.append('\n');
			}
			if (line.contains("%{include")) {
				expanded.append(include(line, lineNumber, classPath));
				continue;
			}
			if (!line.contains("%{snippet")) {
				expanded.append(line);
				continue;
			}
			Matcher matcher = SNIPPET.matcher(line);
			if (!matcher.matches()) {
				throw new IllegalArgumentException("Line " + lineNumber
						+ " of the guide must hold only %{snippet|id=<id>|file=<file>}, with the id optional");
			}

			// The snippet's id and file
			Map<String, String> parameters = new LinkedHashMap<>();
			for (String parameter : matcher.group(1).split("\\|")) {
				if (parameter.isBlank()) {
					continue;
				}
				int equals = parameter.indexOf('=');
				if (equals < 1) {
					throw new IllegalArgumentException("Line " + lineNumber + " of the guide has " + parameter
							+ ", which is not name=value");
				}
				parameters.put(parameter.substring(0, equals).trim(), parameter.substring(equals + 1).trim());
			}
			String id = parameters.remove("id");
			String file = parameters.remove("file");
			parameters.remove("ignoreDownloadError"); // as tutorials write, and always an error here
			if (!parameters.isEmpty()) {
				throw new IllegalArgumentException("Line " + lineNumber + " of the guide has " + parameters.keySet()
						+ ", but a snippet takes only id and file");
			}
			if ((file == null) || file.isEmpty()) {
				throw new IllegalArgumentException("Line " + lineNumber + " of the guide names no file");
			}
			Path path = folder.resolve(file).normalize();
			if (!path.startsWith(folder.normalize())) {
				throw new IllegalArgumentException(
						"Line " + lineNumber + " of the guide names " + file + ", outside the component");
			}
			if (!Files.isRegularFile(path)) {
				throw new IllegalArgumentException(
						"Line " + lineNumber + " of the guide names " + file + ", which does not exist");
			}

			// The snippet, or the whole file
			String snippet;
			if ((id == null) || id.isEmpty()) {
				snippet = Files.readString(path, StandardCharsets.UTF_8);
			} else {
				try {
					snippet = new SnippetReader(path.toUri().toURL(), StandardCharsets.UTF_8.name()).readSnippet(id)
							.toString();
				} catch (IOException ex) {
					snippet = ""; // marker not found
				}
			}
			snippet = snippet.replace("\r\n", "\n").replaceAll("(?m)^.*(START|END) SNIPPET:.*\n?", ""); // nested
			snippet = outdent(snippet.replaceAll("^\n+", "").replaceAll("\\s+$", ""));
			if (snippet.isEmpty()) {
				throw new IllegalArgumentException("Line " + lineNumber + " of the guide takes nothing from " + file
						+ ((id == null) || id.isEmpty() ? ""
								: ". Mark the snippet with START SNIPPET: " + id + " and END SNIPPET: " + id));
			}

			// As a fenced block, in the file's language
			String name = path.getFileName().toString();
			int dot = name.lastIndexOf('.');
			String language = (dot < 0) ? ""
					: LANGUAGES.getOrDefault(name.substring(dot + 1).toLowerCase(Locale.ROOT), "");
			expanded.append("```").append(language).append('\n').append(snippet).append("\n```");
			if (!files.contains(file)) {
				files.add(file);
			}
		}
		return new GuideSnippets(expanded.toString(), files);
	}

	/**
	 * Obtains the text of a shared file the guide includes.
	 */
	private static String include(String line, int lineNumber, ClassLoader classPath)
			throws IllegalArgumentException, IOException {
		Matcher matcher = INCLUDE.matcher(line);
		if (!matcher.matches()) {
			throw new IllegalArgumentException(
					"Line " + lineNumber + " of the guide must hold only %{include|resource=<file on the class path>}");
		}
		String resource = matcher.group(1).trim();
		if (!resource.endsWith(".md")) {
			throw new IllegalArgumentException(
					"Line " + lineNumber + " of the guide includes " + resource + ", which is not markdown");
		}
		byte[] content;
		try (java.io.InputStream input = (classPath == null) ? null : classPath.getResourceAsStream(resource)) {
			if (input == null) {
				throw new IllegalArgumentException("Line " + lineNumber + " of the guide includes " + resource
						+ ", which is not on the class path. Add the dependency holding it");
			}
			content = input.readAllBytes();
		}
		String text = new String(content, StandardCharsets.UTF_8).replace("\r\n", "\n").strip();
		if (text.isEmpty()) {
			throw new IllegalArgumentException("Line " + lineNumber + " of the guide includes " + resource
					+ ", which is empty");
		}
		if (text.contains("%{")) {
			throw new IllegalArgumentException("Line " + lineNumber + " of the guide includes " + resource
					+ ", which itself names a snippet or include, which is not taken");
		}
		return text;
	}

	/**
	 * Removes the indent every line shares, of tabs or spaces, as Doxia leaves
	 * tabs.
	 */
	private static String outdent(String snippet) {
		String[] lines = snippet.split("\n", -1);
		String shared = null;
		for (String line : lines) {
			if (line.isBlank()) {
				continue;
			}
			String indent = line.substring(0, line.length() - line.stripLeading().length());
			if (shared == null) {
				shared = indent;
			} else {
				int common = 0;
				while ((common < shared.length()) && (common < indent.length())
						&& (shared.charAt(common) == indent.charAt(common))) {
					common++;
				}
				shared = shared.substring(0, common);
			}
		}
		if ((shared == null) || shared.isEmpty()) {
			return snippet;
		}
		StringBuilder outdented = new StringBuilder();
		for (int i = 0; i < lines.length; i++) {
			if (i > 0) {
				outdented.append('\n');
			}
			outdented.append(lines[i].startsWith(shared) ? lines[i].substring(shared.length()) : lines[i].strip());
		}
		return outdented.toString();
	}

	private GuideSnippets(String guide, List<String> files) {
		this.guide = guide;
		this.files = Collections.unmodifiableList(files);
	}

	/**
	 * Obtains the guide with its snippets put in.
	 *
	 * @return Guide.
	 */
	public String getGuide() {
		return this.guide;
	}

	/**
	 * Obtains the files snippets were taken from.
	 *
	 * @return Files, relative to the component's folder.
	 */
	public List<String> getFiles() {
		return this.files;
	}

}
