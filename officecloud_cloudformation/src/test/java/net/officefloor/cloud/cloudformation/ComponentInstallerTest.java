package net.officefloor.cloud.cloudformation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the {@link ComponentInstaller}, with its {@link ComponentNeed} and
 * {@link ComponentValue} instances.
 *
 * @author Daniel Sagenschneider
 */
public class ComponentInstallerTest {

	/**
	 * A component with no installer of its own changes nothing.
	 */
	@Test
	public void nothingByDefault() throws Exception {
		ComponentInstaller installer = new ComponentInstaller() {
		};
		Properties properties = new Properties();
		installer.install(properties);
		installer.remove(properties);
		assertEquals(Map.of(), properties.values);
		assertEquals(List.of(), installer.getNeeds());
		assertEquals(List.of(), installer.getValues(values(null)));
	}

	/**
	 * Installing sets properties, and removing takes them out again.
	 */
	@Test
	public void installThenRemove() throws Exception {
		ComponentInstaller installer = new ExampleInstaller();
		Properties properties = new Properties();
		installer.install(properties);
		installer.install(properties);
		assertEquals(Map.of("callback.url", "/api/auth/callback"), properties.values);
		installer.remove(properties);
		assertEquals(Map.of(), properties.values);
	}

	/**
	 * Values are worked out from the application, once it has an address.
	 */
	@Test
	public void values() throws Exception {
		ComponentInstaller installer = new ExampleInstaller();
		assertEquals(List.of(), installer.getValues(values(null)));
		List<ComponentValue> values = installer.getValues(values("https://shop.example.com"));
		assertEquals(1, values.size());
		assertEquals("javascript-origin", values.get(0).getId());
		assertEquals("https://shop.example.com", values.get(0).getValue());
	}

	/**
	 * A setting is checked against its pattern.
	 */
	@Test
	public void setting() {
		ComponentNeed need = ComponentNeed.setting("domain", "Start of the sign in address", "cognito.domain",
				"[a-z][a-z0-9-]{0,62}");
		assertEquals(ComponentNeed.Kind.SETTING, need.getKind());
		assertEquals(Optional.of("cognito.domain"), need.getProperty());
		assertEquals(List.of(), need.getSecrets());
		assertTrue(need.isValidSetting("my-shop"));
		assertFalse(need.isValidSetting("My Shop"));
		assertFalse(need.isValidSetting(" "));
		assertTrue(ComponentNeed.setting("name", "Name", "example.name", null).isValidSetting("Any name"));
		assertThrows(IllegalArgumentException.class, () -> ComponentNeed.setting("domain", "Domain", " ", null));
		assertThrows(IllegalArgumentException.class, () -> ComponentNeed.setting("domain", "Domain", "cognito.domain", "["));
	}

	/**
	 * A secret names where it is saved.
	 */
	@Test
	public void secret() {
		ComponentNeed need = ComponentNeed.secret("client-secret", "Client secret from Google's console",
				"cognito.provider.google.client_secret");
		assertEquals(ComponentNeed.Kind.SECRET, need.getKind());
		assertEquals(List.of("cognito.provider.google.client_secret"), need.getSecrets());
		assertEquals(Optional.empty(), need.getProperty());
		assertFalse(need.isValidSetting("value"), "A secret is never a setting");
		assertThrows(IllegalArgumentException.class, () -> ComponentNeed.secret("client-secret", "Secret", " "));
		assertFalse(need.toString().contains("cognito.provider"), "Says only which need");
	}

	/**
	 * A file gives exactly the secrets it names.
	 */
	@Test
	public void file() {
		ComponentNeed need = ComponentNeed.file("client-file", "Client file from Google's console",
				List.of("id", "secret"), (file) -> {
					String[] parts = new String(file, StandardCharsets.UTF_8).split(",");
					Map<String, String> secrets = new HashMap<>();
					for (int i = 0; i < parts.length; i++) {
						secrets.put((i == 0) ? "id" : "secret", parts[i]);
					}
					return secrets;
				});
		assertEquals(ComponentNeed.Kind.FILE, need.getKind());
		assertEquals(Map.of("id", "ID", "secret", "SECRET"), need.readFile(bytes("ID,SECRET")));
		IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
				() -> need.readFile(bytes("ONLY-ID")));
		assertEquals("The file did not give id, secret", missing.getMessage());
		IllegalArgumentException blank = assertThrows(IllegalArgumentException.class,
				() -> need.readFile(bytes("ID, ")));
		assertFalse(blank.getMessage().contains("ID"), "Never the file's content");
		assertThrows(IllegalArgumentException.class, () -> need.readFile(new byte[0]));
		assertThrows(IllegalArgumentException.class,
				() -> ComponentNeed.setting("domain", "Domain", "cognito.domain", null).readFile(bytes("x")));
	}

	/**
	 * Needs and values must be valid.
	 */
	@Test
	public void invalid() {
		assertThrows(IllegalArgumentException.class, () -> ComponentNeed.secret("Client Secret", "Secret", "s"));
		assertThrows(IllegalArgumentException.class, () -> ComponentNeed.secret("secret", " ", "s"));
		assertThrows(IllegalArgumentException.class, () -> ComponentNeed.file("file", "File", List.of(), (f) -> null));
		assertThrows(IllegalArgumentException.class,
				() -> ComponentNeed.file("file", "File", List.of("a", "a"), (f) -> null));
		assertThrows(IllegalArgumentException.class, () -> ComponentNeed.file("file", "File", List.of("a"), null));
		assertThrows(IllegalArgumentException.class, () -> new ComponentValue("Origin", "Origin", "x"));
		assertThrows(IllegalArgumentException.class, () -> new ComponentValue("origin", " ", "x"));
		assertThrows(IllegalArgumentException.class, () -> new ComponentValue("origin", "Origin", null));
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

	private static ComponentValuesContext values(String address) {
		return new ComponentValuesContext() {

			@Override
			public Optional<String> getProperty(String name) {
				return Optional.empty();
			}

			@Override
			public String getRegion() {
				return "us-east-1";
			}

			@Override
			public Optional<String> getApplicationAddress() {
				return Optional.ofNullable(address);
			}
		};
	}

	/**
	 * Installer as a sign in provider's might be.
	 */
	private static class ExampleInstaller implements ComponentInstaller {

		@Override
		public void install(ComponentInstallContext context) {
			context.setProperty("callback.url", "/api/auth/callback");
		}

		@Override
		public void remove(ComponentInstallContext context) {
			context.removeProperty("callback.url");
		}

		@Override
		public List<ComponentValue> getValues(ComponentValuesContext context) {
			return context.getApplicationAddress()
					.map((address) -> List.of(new ComponentValue("javascript-origin",
							"Authorised JavaScript origins, in Google's console", address)))
					.orElse(List.of());
		}
	}

	@Test
	public void settingNamedByItsComponent() {
		assertThrows(IllegalArgumentException.class, () -> ComponentNeed.setting("domain", "Domain", "domain", null),
				"Must say whose file it is in");
		ComponentSettings.Name name = ComponentSettings.name("password.mfa.issuer");
		assertEquals("password", name.component());
		assertEquals("mfa.issuer", name.property(), "Only the first part is the component");
		assertEquals("password.mfa.issuer", name.qualified());
		assertThrows(IllegalArgumentException.class, () -> ComponentSettings.name("Cognito.domain"));
		assertThrows(IllegalArgumentException.class, () -> ComponentSettings.name("cognito."));
	}

	@Test
	public void settingsFileOfEachComponent() {
		assertEquals("officecloud", ComponentSettings.folder("officecloud_cognito"));
		assertEquals("officeauthentication", ComponentSettings.folder("officeauthentication_password"));
		assertEquals("mine", ComponentSettings.folder("mine"), "No underscore, its whole name");
		assertEquals("officeauthentication/password.properties",
				ComponentSettings.file("officeauthentication", "password"));
		assertThrows(IllegalArgumentException.class, () -> ComponentSettings.file("officecloud", "../other"));
		assertThrows(IllegalArgumentException.class, () -> ComponentSettings.file("../up", "cognito"));
	}

	@Test
	public void readsSettingsFromClassPath(@TempDir Path folder)
			throws Exception {
		Path file = folder.resolve("officecloud/cognito.properties");
		Files.createDirectories(file.getParent());
		Files.writeString(file, "domain=my-shop\ncallback.url=/api/auth/callback\n");
		try (URLClassLoader loader = new URLClassLoader(new URL[] { folder.toUri().toURL() },
				null)) {
			assertEquals(Map.of("domain", "my-shop", "callback.url", "/api/auth/callback"),
					ComponentSettings.read(loader, "officecloud/cognito.properties"));
			assertEquals(Map.of(), ComponentSettings.read(loader, "officecloud/storage.properties"), "None yet");
		}
	}

	@Test
	public void needAsData() {
		ComponentNeed setting = ComponentNeed.setting("domain", "Domain", "cognito.domain", "[a-z]+");
		assertEquals(Map.of("id", "domain", "kind", "setting", "description", "Domain", "property", "cognito.domain",
				"pattern", "[a-z]+", "secrets", List.of()), setting.toDescription());
		ComponentNeed read = ComponentNeed.fromDescription(setting.toDescription());
		assertTrue(read.isValidSetting("abc"));
		assertEquals(ComponentNeed.Kind.SETTING, read.getKind());
		ComponentNeed secret = ComponentNeed.fromDescription(
				ComponentNeed.secret("client-secret", "Secret", "cognito.provider.google.client_secret").toDescription());
		assertEquals(List.of("cognito.provider.google.client_secret"), secret.getSecrets());
		ComponentNeed file = ComponentNeed.fromDescription(ComponentNeed
				.file("key", "Key", List.of("key"), (bytes) -> Map.of("key", "value")).toDescription());
		assertEquals(ComponentNeed.Kind.FILE, file.getKind());
		assertThrows(IllegalArgumentException.class, () -> file.readFile(bytes("x")),
				"Only the component's own code reads it");
		assertThrows(IllegalArgumentException.class,
				() -> ComponentNeed.fromDescription(Map.of("id", "x", "kind", "other", "description", "X")));
	}

	/**
	 * Configuration of an application, held in memory.
	 */
	private static class Properties implements ComponentInstallContext {

		private final Map<String, String> values = new HashMap<>();

		@Override
		public String getComponentName() {
			return "example";
		}

		@Override
		public Optional<String> getProperty(String name) {
			return Optional.ofNullable(this.values.get(name));
		}

		@Override
		public void setProperty(String name, String value) {
			this.values.put(name, value);
		}

		@Override
		public void removeProperty(String name) {
			this.values.remove(name);
		}
	}

}
