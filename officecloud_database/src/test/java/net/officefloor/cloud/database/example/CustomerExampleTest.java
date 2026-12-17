package net.officefloor.cloud.database.example;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.postgresql.ds.PGSimpleDataSource;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.database.DatabaseDataSourceManagedObjectSource;
import net.officefloor.cloud.database.DatabaseMigration;
import net.officefloor.cloud.database.DatabaseSeedType;
import net.officefloor.cloud.database.DsqlDataSource;
import net.officefloor.cloud.database.MigrationException;
import net.officefloor.cloud.database.MigrateDeploymentType;
import net.officefloor.cloud.database.Migrations;
import net.officefloor.cloud.database.SchemaPath;
import net.officefloor.cloud.database.SchemaValidation;
import net.officefloor.cloud.database.test.LocalDatabaseExtension;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.awscore.client.builder.AwsSyncClientBuilder;

/**
 * Tests the guide's example: its migrations apply, its seed data loads, its
 * {@link Customer} matches the schema they make, and its steps keep and find
 * customers.
 *
 * @author Daniel Sagenschneider
 */
public class CustomerExampleTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final LocalDatabaseExtension database = new LocalDatabaseExtension(emulator);

	/**
	 * The example's resources, holding its migrations and seed data.
	 */
	private static final Path EXAMPLE = Path.of("src/test/example");

	private static final UUID ANN = UUID.fromString("00000000-0000-0000-0000-000000000001");

	private final List<String> progress = new ArrayList<>();

	@BeforeEach
	public void clear() throws Exception {
		database.clear();
	}

	/**
	 * Ensures the example's migrations are those DSQL accepts, and apply in order.
	 */
	@UsesAwsEmulatorTest
	public void migrations() throws Exception {
		List<DatabaseMigration.Applied> applied = this.migrate();
		assertEquals(List.of("V1__create_customer.sql", "V2__index_customer_name.sql",
				"V3__add_customer_newsletter.sql"), applied.stream().map(DatabaseMigration.Applied::file).toList());
	}

	/**
	 * Ensures the migrations applied are read back from the history, only
	 * reading, and the path from them passes, though the stand in applied its
	 * own text of the index.
	 */
	@UsesAwsEmulatorTest
	public void readApplied() throws Exception {
		Migrations migrations = this.example();
		Map<String, Object> settings = Map.of(MigrateDeploymentType.SETTING_CLUSTER, "database",
				MigrateDeploymentType.SETTING_MIGRATIONS, migrations.save());
		MigrateDeploymentType type = new MigrateDeploymentType();
		assertEquals(Map.of(MigrateDeploymentType.READ_CLUSTER, "database", MigrateDeploymentType.READ_APPLIED,
				List.of()), type.read(settings, this.context()));
		MigrateDeploymentType.migrate(settings, this.context());

		// Read back
		Map<String, Object> read = type.read(settings, this.context());
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> applied = (List<Map<String, Object>>) read.get(MigrateDeploymentType.READ_APPLIED);
		assertEquals(List.of("1", "2", "3"), applied.stream().map((each) -> each.get("version")).toList());
		assertEquals(List.of("V1__create_customer.sql", "V2__index_customer_name.sql",
				"V3__add_customer_newsletter.sql"), applied.stream().map((each) -> each.get("script")).toList());
		List<DatabaseMigration.History> history = new ArrayList<>();
		for (Map<String, Object> each : applied) {
			assertTrue(each.get("checksum") instanceof Integer, "Should have checksum: " + each);
			history.add(new DatabaseMigration.History((String) each.get("version"), (String) each.get("script"),
					(Integer) each.get("checksum")));
		}

		// The path from what is applied, with nothing new
		try (URLClassLoader application = applicationClassLoader()) {
			assertEquals(List.of(), SchemaPath.check(dataSource(), database::clear, migrations, history, migrations,
					application, this.progress::add));
		}
	}

	/**
	 * Ensures the steps keep and find customers, reading a customer kept before
	 * <code>newsletter</code> was added with its default.
	 */
	@UsesAwsEmulatorTest
	public void keepAndFind() throws Exception {
		this.migrate();
		new DatabaseSeedType().load(Map.of(DatabaseSeedType.SETTING_CLUSTER, "database"), EXAMPLE.resolve("seed"),
				this.context());

		try (EntityManagerFactory factory = new HibernatePersistenceConfiguration("app")
				.managedClass(Customer.class).property("jakarta.persistence.nonJtaDataSource", dataSource())
				.property("hibernate.hbm2ddl.auto", "validate").createEntityManagerFactory()) {

			// Seeded before newsletter was added
			Customer ann = load(factory, ANN.toString());
			assertEquals("Ann Lee", ann.getName());
			assertFalse(ann.isNewsletter(), "Empty read as its default");

			// Not kept
			assertThrows(CustomerNotFoundException.class, () -> load(factory, UUID.randomUUID().toString()));
			assertThrows(CustomerNotFoundException.class, () -> load(factory, "not-a-uuid"));

			// Add a customer
			AddCustomer.CustomerRequest request = new AddCustomer.CustomerRequest();
			request.name = "Ann Smith";
			request.email = "smith@example.com";
			request.newsletter = true;
			Customer[] added = new Customer[1];
			inTransaction(factory, (entityManager) -> new AddCustomer().add(request, entityManager,
					(customer) -> added[0] = customer));
			Customer smith = load(factory, added[0].getId().toString());
			assertTrue(smith.isNewsletter(), "Kept with newsletter");

			// Find by the start of the name
			List<List<Customer>> found = new ArrayList<>();
			inTransaction(factory,
					(entityManager) -> new FindCustomers().find("Ann", entityManager, (list) -> found.add(list)));
			assertEquals(List.of("Ann Lee", "Ann Smith"), found.get(0).stream().map(Customer::getName).toList());
		}
	}

	/**
	 * Ensures the release pipeline's check finds an entity mapping a column no
	 * migration made, and passes once one does.
	 */
	@UsesAwsEmulatorTest
	public void checkedAfterMigrating() throws Exception {
		try (URLClassLoader application = applicationClassLoader()) {

			// newsletter mapped, but its migration not yet written
			this.migrate("V1__create_customer.sql", "V2__index_customer_name.sql");
			MigrationException ex = assertThrows(MigrationException.class,
					() -> SchemaValidation.validate(dataSource(), application, this.progress::add));
			assertEquals("schema_not_valid", ex.getReason().getStatus());
			assertTrue(ex.getMessage().startsWith("The entities of app do not match the database: "),
					ex.getMessage());
			assertTrue(ex.getMessage().contains("newsletter"), ex.getMessage());

			// Once written
			this.migrate();
			assertEquals(List.of("app"), SchemaValidation.validate(dataSource(), application, this.progress::add));
			assertTrue(this.progress.contains("Checking the entities of app match the database"),
					this.progress.toString());
		}
	}

	/**
	 * The application's class path, holding only the example's persistence unit.
	 */
	private static URLClassLoader applicationClassLoader() throws Exception {
		return new URLClassLoader(new URL[] { EXAMPLE.toUri().toURL() }, CustomerExampleTest.class.getClassLoader()) {
			@Override
			public Enumeration<URL> getResources(String name) throws IOException {
				return SchemaValidation.PERSISTENCE_XML.equals(name) ? this.findResources(name)
						: super.getResources(name);
			}
		};
	}

	private Migrations example() throws Exception {
		try (URLClassLoader loader = new URLClassLoader(new URL[] { EXAMPLE.toUri().toURL() }, null)) {
			return Migrations.read(loader);
		}
	}

	private List<DatabaseMigration.Applied> migrate(String... only) throws Exception {
		Migrations migrations = this.example();
		if (only.length > 0) {
			Map<String, Object> saved = new LinkedHashMap<>(migrations.save());
			saved.keySet().retainAll(List.of(only));
			migrations = Migrations.load(saved);
		}
		return DatabaseMigration.migrate(dataSource(), migrations.forLocalStandIn(), this.progress::add);
	}

	private static Customer load(EntityManagerFactory factory, String id) throws CustomerNotFoundException {
		EntityManager entityManager = factory.createEntityManager();
		try {
			Customer[] loaded = new Customer[1];
			new LoadCustomer().load(id, entityManager, (customer) -> loaded[0] = customer);
			return loaded[0];
		} finally {
			entityManager.close();
		}
	}

	/**
	 * Runs as a request does, committed when it ends without failing.
	 */
	private static void inTransaction(EntityManagerFactory factory, Consumer<EntityManager> step) {
		EntityManager entityManager = factory.createEntityManager();
		try {
			entityManager.getTransaction().begin();
			step.accept(entityManager);
			entityManager.getTransaction().commit();
		} finally {
			entityManager.close();
		}
	}

	private static PGSimpleDataSource dataSource() {
		PGSimpleDataSource postgres = new PGSimpleDataSource();
		postgres.setServerNames(new String[] { LocalDatabaseExtension.ENDPOINT });
		postgres.setPortNumbers(new int[] { database.getPort() });
		postgres.setDatabaseName(DatabaseDataSourceManagedObjectSource.DEFAULT_DATABASE);
		postgres.setUser(DsqlDataSource.ADMIN_USERNAME);
		postgres.setPassword("local");
		return postgres;
	}

	/**
	 * What deploying to AWS Emulator gives the work.
	 */
	private AfterDeploymentContext context() {
		List<String> progress = this.progress;
		return new AfterDeploymentContext() {

			@Override
			public String getSetting(String name) {
				throw new IllegalStateException("No setting " + name);
			}

			@Override
			public <B extends AwsClientBuilder<B, C> & AwsSyncClientBuilder<B, C>, C> B configure(B builder) {
				return emulator.configure(builder);
			}

			@Override
			public Optional<URI> getEndpoint() {
				return Optional.of(emulator.getEndpoint());
			}

			@Override
			public String readSecret(String name) {
				throw new IllegalStateException("No secrets");
			}

			@Override
			public void writeSecret(String name, String value) {
				throw new IllegalStateException("No secrets");
			}

			@Override
			public void progress(String message) {
				progress.add(message);
			}
		};
	}

}
