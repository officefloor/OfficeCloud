package net.officefloor.cloud.cognito;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests sign in reads the settings an installer keeps, each component's in its
 * own file, with what Java gives winning.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoSettingsTest {

	/**
	 * Plug in keeping settings of its own.
	 */
	private static class OwnSettingsPlugIn implements SignInPlugIn {

		@Override
		public String getId() {
			return "own";
		}

		@Override
		public Optional<String> getSettingsFile() {
			return Optional.of("officeauthentication/own.properties");
		}
	}

	private static void write(Path folder, String file, String content) throws Exception {
		Path path = folder.resolve(file);
		Files.createDirectories(path.getParent());
		Files.writeString(path, content);
	}

	@Test
	public void eachComponentsFileThenJava(@TempDir Path folder) throws Exception {
		write(folder, CognitoLoginManagedObjectSource.SETTINGS_FILE,
				"domain=my-shop\ncallback.url=/api/auth/callback\nadmin.role=owner\n");
		write(folder, "officeauthentication/own.properties", "mfa.issuer=My Shop\n");
		try (URLClassLoader loader = new URLClassLoader(new URL[] { folder.toUri().toURL() }, null)) {
			assertEquals(Map.of("domain", "my-shop", "callback.url", "/api/auth/callback", "admin.role", "admin",
					"mfa.issuer", "My Shop"),
					CognitoLoginManagedObjectSource.settings(loader, List.of(new OwnSettingsPlugIn()),
							Map.of("admin.role", "admin")),
					"Java wins");
		}
	}

	@Test
	public void noFiles(@TempDir Path folder) throws Exception {
		try (URLClassLoader loader = new URLClassLoader(new URL[] { folder.toUri().toURL() }, null)) {
			assertEquals(Map.of("user.pool", "shop"), CognitoLoginManagedObjectSource.settings(loader,
					List.of(new OwnSettingsPlugIn()), Map.of("user.pool", "shop")));
		}
	}

	@Test
	public void baseFile() {
		assertEquals("officecloud/cognito.properties", CognitoLoginManagedObjectSource.SETTINGS_FILE);
	}

}
