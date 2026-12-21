package net.officefloor.cloud.cloudformation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the {@link ComponentDefinition}, OfficeCloud's shared format.
 *
 * @author Daniel Sagenschneider
 */
public class ComponentDefinitionTest {

	/**
	 * Template as a component's build describes it.
	 */
	private static CloudFormationTemplate described() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		template.addResource("Table", "AWS::DynamoDB::Table", Map.of("TableName", "items")).dependsOn("Other");
		template.allow(List.of("dynamodb:GetItem"), CloudFormationTemplate.getAtt("Table", "Arn"));
		template.setting("officecloud.table", CloudFormationTemplate.ref("Table"));
		template.parameter("CodeBucket", "Bucket the code is uploaded to");
		template.secretsPath("/officecloud/");
		template.requireSecret("key", CloudFormationTemplate.SecretSource.GENERATED_KEY, "Key for sessions");
		WebAcl.of(template).rateLimit("SignIn", 20, "POST", List.of("/auth/login"));
		FrontDoor.of(template).addApi("Api", Map.of("DomainName", "api.example.com"), List.of("/api/*"));
		return template;
	}

	@Test
	public void loadsWhatWasAdded() {
		ComponentDefinition definition = ComponentDefinition.read(ComponentDefinition.write(described(), "app"));
		assertEquals("app", definition.getComponent());

		// Loaded, it gives the same as described directly
		CloudFormationTemplate loaded = new CloudFormationTemplate();
		definition.load(loaded);
		CloudFormationTemplate direct = described();
		assertEquals(direct.toJson(), loaded.toJson());
		assertEquals(direct.getStacks().get(FrontDoor.EDGE_FIRST_STACK).toJson(),
				loaded.getStacks().get(FrontDoor.EDGE_FIRST_STACK).toJson(), "Rules restored");

		// Each entry recorded as the component's
		assertEquals("app", loaded.getResources().get("Table").getComponent());
		assertEquals("app", loaded.getStatements().get(0).getComponent());
		assertEquals(java.util.Set.of("app"), loaded.getSettingComponents("officecloud.table"));
	}

	@Test
	public void keepsWhatRunsLocallyAndSeeds() {
		CloudFormationTemplate template = described();
		template.addResource("Function", "AWS::Lambda::Function", Map.of()).notRunLocally();
		template.addResource("Pool", "AWS::Cognito::UserPool", Map.of()).kept();
		template.seed("store-items", "store", Map.of("table", "items"));
		template.seed("store-items", "store", Map.of("table", "other")); // once for each id
		ComponentDefinition definition = ComponentDefinition.read(ComponentDefinition.write(template, "app"));

		CloudFormationTemplate loaded = new CloudFormationTemplate();
		definition.load(loaded);
		assertEquals(List.of("Function"), loaded.getNotRunLocally());
		assertTrue(loaded.getResources().get("Table").isRunLocally());
		assertTrue(loaded.getResources().get("Pool").isKept());
		assertFalse(loaded.getResources().get("Table").isKept());
		Seed seed = loaded.getSeeds().get("store-items");
		assertEquals("store", seed.getType());
		assertEquals(Map.of("table", "items"), seed.getSettings());
		assertEquals("app", seed.getComponent(), "Recorded as the component's");

		// A copy, as made for AWS Emulator, keeps both
		CloudFormationTemplate copy = loaded.copy();
		assertEquals(List.of("Function"), copy.getNotRunLocally());
		assertTrue(copy.getResources().get("Pool").isKept());
		assertEquals(loaded.getSeeds(), copy.getSeeds());
	}

	@Test
	public void seedsAreData() {
		assertThrows(IllegalArgumentException.class, () -> new Seed("", "store", Map.of(), null));
		assertThrows(IllegalArgumentException.class, () -> new Seed("id", "Not A Type", Map.of(), null));
		assertThrows(IllegalArgumentException.class,
				() -> new Seed("id", "store", Map.of("table", new Object()), null));
		IllegalStateException failure = assertThrows(IllegalStateException.class,
				() -> new Seed("id", "unknown", Map.of(), null).load(Path.of("seed"), null));
		assertTrue(failure.getMessage().contains("unknown"), failure.getMessage());
	}

	@Test
	public void keepsWhereSessionsAreLookedIn() {
		CloudFormationTemplate template = described();
		template.sessionLookup("cognito-sessions", "cognito-sessions", Map.of("table", "sessions"));
		template.sessionLookup("cognito-sessions", "cognito-sessions", Map.of("table", "other")); // once
		ComponentDefinition definition = ComponentDefinition.read(ComponentDefinition.write(template, "app"));

		CloudFormationTemplate loaded = new CloudFormationTemplate();
		definition.load(loaded);
		SessionLookup lookup = loaded.getSessionLookups().get("cognito-sessions");
		assertEquals("cognito-sessions", lookup.getType());
		assertEquals(Map.of("table", "sessions"), lookup.getSettings());
		assertEquals("app", lookup.getComponent(), "Recorded as the component's");
		assertEquals(loaded.getSessionLookups(), loaded.copy().getSessionLookups(), "Kept for AWS Emulator");
	}

	@Test
	public void keepsWhereAPersonSignsIn() {
		CloudFormationTemplate template = described();
		template.signIn("cognito-login-api-auth", "/api/auth/login");
		template.signIn("cognito-login-api-auth", "/other/login"); // once
		ComponentDefinition definition = ComponentDefinition.read(ComponentDefinition.write(template, "app"));

		CloudFormationTemplate loaded = new CloudFormationTemplate();
		definition.load(loaded);
		SignIn signIn = loaded.getSignIns().get("cognito-login-api-auth");
		assertEquals("/api/auth/login", signIn.getPath());
		assertEquals("app", signIn.getComponent(), "Recorded as the component's");
		assertEquals(loaded.getSignIns(), loaded.copy().getSignIns(), "Kept for AWS Emulator");
		assertEquals(Map.of("Id", "cognito-login-api-auth", "Path", "/api/auth/login", "Component", "app"),
				signIn.save());
	}

	@Test
	public void keepsWhoProvidesASecretAndWhoReusesIt() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		template.setComponent("cognito");
		template.requireSecret("cognito.provider.google.client_secret", CloudFormationTemplate.SecretSource.PROVIDED,
				"Google's client secret", CloudFormationTemplate.LocalSecret.TEXT);
		template.setComponent("google");
		template.requireSecret("cognito.provider.google.client_secret", CloudFormationTemplate.SecretSource.PROVIDED,
				"Google's client secret");
		template.requireSecret("cognito.provider.google.client_secret", CloudFormationTemplate.SecretSource.PROVIDED,
				"Google's client secret"); // once
		CloudFormationTemplate.SecretRequirement secret = template.getSecrets().get(0);
		assertEquals(java.util.List.of("cognito", "google"), secret.getComponents(), "Provided, then reused");
		assertEquals(CloudFormationTemplate.LocalSecret.TEXT, secret.getLocal());

		// The made up secret kept in a component's own definition
		ComponentDefinition definition = ComponentDefinition
				.read(ComponentDefinition.write(template.copy(), "cognito"));
		CloudFormationTemplate loaded = new CloudFormationTemplate();
		definition.load(loaded);
		assertEquals(CloudFormationTemplate.LocalSecret.TEXT, loaded.getSecrets().get(0).getLocal());
		assertEquals(java.util.List.of("cognito"), loaded.getSecrets().get(0).getComponents(), "Its own");
	}

	@Test
	public void keepsTheWaysAnAdministratorIsMade() {
		CloudFormationTemplate template = described();
		template.administratorWay("password", "User name and password", null, "cognito-users",
				Map.of("Mode", "administrator"));
		template.administratorWay("google", "Google", "/api/auth/login/google", "cognito-users",
				Map.of("Mode", "signed-in"));
		template.administratorWay("google", "Other", null, "other", Map.of()); // once
		ComponentDefinition definition = ComponentDefinition.read(ComponentDefinition.write(template, "app"));

		CloudFormationTemplate loaded = new CloudFormationTemplate();
		definition.load(loaded);
		assertEquals(java.util.List.of("password", "google"),
				java.util.List.copyOf(loaded.getAdministratorWays().keySet()), "In the order added");
		AdministratorWay google = loaded.getAdministratorWays().get("google");
		assertEquals("Google", google.getLabel());
		assertEquals("/api/auth/login/google", google.getSignInPath());
		assertEquals("cognito-users", google.getWork());
		assertEquals(Map.of("Mode", "signed-in"), google.getSettings());
		assertEquals("app", google.getComponent(), "Recorded as the component's");
		assertEquals(null, loaded.getAdministratorWays().get("password").getSignInPath());
		assertEquals(loaded.getAdministratorWays(), loaded.copy().getAdministratorWays(), "Kept for AWS Emulator");
		assertThrows(IllegalArgumentException.class, () -> new AdministratorWay("Bad", "x", null, "w", null, null));
		assertThrows(IllegalArgumentException.class, () -> new AdministratorWay("id", " ", null, "w", null, null));
		assertThrows(IllegalArgumentException.class, () -> new AdministratorWay("id", "x", "login", "w", null, null));
		assertThrows(IllegalArgumentException.class, () -> new AdministratorWay("id", "x", null, "", null, null));
	}

	@Test
	public void signInsAreValid() {
		assertThrows(IllegalArgumentException.class, () -> new SignIn("", "/login", null));
		assertThrows(IllegalArgumentException.class, () -> new SignIn("id", "login", null));
		assertThrows(IllegalArgumentException.class, () -> new SignIn("id", "/a/../login", null));
		assertThrows(IllegalArgumentException.class, () -> new SignIn("id", "/login?x=1", null));
	}

	@Test
	public void sessionLookupsAreData() {
		assertThrows(IllegalArgumentException.class, () -> new SessionLookup("", "cognito-sessions", Map.of(), null));
		assertThrows(IllegalArgumentException.class, () -> new SessionLookup("id", "Not A Type", Map.of(), null));
		IllegalStateException failure = assertThrows(IllegalStateException.class,
				() -> new SessionLookup("id", "unknown", Map.of(), null).open(null));
		assertTrue(failure.getMessage().contains("unknown"), failure.getMessage());
	}

	@Test
	public void neverHoldsSecretValues() {
		String json = ComponentDefinition.write(described(), "app");
		assertTrue(json.contains("\"Name\":\"key\""), json);
		assertTrue(json.contains("\"Source\":\"GENERATED_KEY\""), json);
		assertTrue(!json.contains("Value"), "Only that the secret is needed");
	}

	@Test
	public void onlyWhatWasAdded() {
		CloudFormationTemplate template = described();
		template.toJson(); // completes
		IllegalStateException failure = assertThrows(IllegalStateException.class,
				() -> ComponentDefinition.write(template, "app"));
		assertTrue(failure.getMessage().contains("before completing"), failure.getMessage());
	}

	@Test
	public void refusesWhatItCannotRead() {
		assertThrows(IllegalArgumentException.class, () -> ComponentDefinition.read("not json"));
		assertThrows(IllegalArgumentException.class, () -> ComponentDefinition.read("{\"Format\":\"other\"}"));
		IllegalArgumentException newer = assertThrows(IllegalArgumentException.class, () -> ComponentDefinition
				.read("{\"Format\":\"officecloud.component\",\"Version\":99,\"Component\":\"app\"}"));
		assertTrue(newer.getMessage().contains("newer"), newer.getMessage());
		assertThrows(IllegalArgumentException.class, () -> ComponentDefinition
				.read("{\"Format\":\"officecloud.component\",\"Version\":1,\"Component\":\"Has Spaces\"}"));
		assertThrows(IllegalArgumentException.class, () -> ComponentDefinition.read(
				"{\"Format\":\"officecloud.component\",\"Version\":1,\"Component\":\"app\",\"Parts\":{\"unknown\":{}}}")
				.load(new CloudFormationTemplate()));
	}

	@Test
	public void foundInFolder(@TempDir Path folder) throws Exception {
		Path file = folder.resolve(ComponentDefinition.FOLDER_LOCATIONS.get(1));
		Files.createDirectories(file.getParent());
		Files.writeString(file, ComponentDefinition.write(described(), "frontend"));
		assertEquals("frontend", ComponentDefinition.find(folder).getComponent());
	}

	@Test
	public void foundInJar(@TempDir Path folder) throws Exception {
		Path jar = folder.resolve("app-1.0.0.jar");
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
			zip.putNextEntry(new ZipEntry(ComponentDefinition.JAR_ENTRY));
			zip.write(ComponentDefinition.write(described(), "app").getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		assertEquals("app", ComponentDefinition.find(jar).getComponent());
	}

	@Test
	public void notFound(@TempDir Path folder) {
		Exception failure = assertThrows(java.io.IOException.class, () -> ComponentDefinition.find(folder));
		assertTrue(failure.getMessage().contains("Build the component first"), failure.getMessage());
	}

}
