package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import jakarta.persistence.EntityManager;
import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.database.test.LocalDatabaseExtension;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.test.managedobject.ManagedObjectLoaderUtil;
import net.officefloor.compile.test.managedobject.ManagedObjectTypeBuilder;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.jpa.JpaManagedObjectSource;
import net.officefloor.jpa.JpaManagedObjectSource.DependencyType;
import net.officefloor.jpa.hibernate.HibernateJpaManagedObjectSource;
import net.officefloor.plugin.section.clazz.Parameter;
import software.amazon.awssdk.services.dsql.model.GetClusterResponse;
import software.amazon.awssdk.services.dsql.DsqlClient;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.cloudformation.AfterDeploymentWork;
import java.util.Set;
import java.util.Map;
import java.util.List;

/**
 * Tests JPA through {@link DatabaseDataSourceManagedObjectSource}, against the
 * local database.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseJpaTest {

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final LocalDatabaseExtension database = new LocalDatabaseExtension(emulator);

	private static final OffsetDateTime CREATED = OffsetDateTime.of(2026, 11, 27, 10, 30, 0, 0, ZoneOffset.UTC);

	/**
	 * Ensure correct specification.
	 */
	@Test
	public void specification() {
		// No required properties: the cluster is managed unless an endpoint is named
		ManagedObjectLoaderUtil.validateSpecification(DatabaseDataSourceManagedObjectSource.class);
	}

	/**
	 * Ensure correct meta-data.
	 */
	@Test
	public void metaData() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(javax.sql.DataSource.class);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, DatabaseDataSourceManagedObjectSource.class,
				DatabaseDataSourceManagedObjectSource.PROPERTY_ENDPOINT, "test.dsql.us-east-1.on.aws",
				DatabaseDataSourceManagedObjectSource.PROPERTY_REGION, "us-east-1");
	}

	/**
	 * Ensure an entity is saved through JPA, then found again.
	 */
	@UsesAwsEmulatorTest
	public void saveAndFind() throws Throwable {

		// Save through JPA
		try (OfficeFloor officeFloor = compile()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.save", "first note");
		}
		UUID id = NoteSection.savedId;
		assertNotNull(id, "Should save note");

		// Check directly in the database
		try (Connection connection = database.getConnection()) {
			ResultSet rs = connection.createStatement()
					.executeQuery("SELECT text, count, done, amount FROM note WHERE id = '" + id + "'");
			assertTrue(rs.next(), "Should store note");
			assertEquals("first note", rs.getString("text"));
			assertEquals(3, rs.getInt("count"));
			assertTrue(rs.getBoolean("done"));
			assertEquals(new BigDecimal("1.50"), rs.getBigDecimal("amount"), "Should keep decimal scale");
		}

		// Find through JPA, starting again with the migrations already applied
		NoteSection.found = null;
		try (OfficeFloor officeFloor = compile()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.find", id);
		}
		Note found = NoteSection.found;
		assertNotNull(found, "Should find note");
		assertEquals("first note", found.getText());
		assertEquals(3, found.getCount());
		assertTrue(found.isDone());
		assertEquals(new BigDecimal("1.50"), found.getAmount());
		assertTrue(CREATED.isEqual(found.getCreated()), "Incorrect created: " + found.getCreated());
	}

	@UsesAwsEmulatorTest
	public void clusterCreatedFromTemplate() throws Exception {
		try (OfficeFloor officeFloor = compile()) {
			String identifier = emulator.getDeployment()
					.getSetting(DsqlDeployment.clusterSetting(DatabaseDataSourceManagedObjectSource.DEFAULT_CLUSTER));
			try (DsqlClient dsql = emulator.client(DsqlClient.builder())) {
				GetClusterResponse cluster = dsql.getCluster((request) -> request.identifier(identifier));
				assertEquals(identifier, cluster.identifier(), "Cluster created by the stack");
			}
		}
	}

	@Test
	public void describesClusterWhileCompiling() throws Exception {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null); // only collect, no AWS
		AwsDeployment.setCurrent(collect);
		try {
			CompileOfficeFloor compile = new CompileOfficeFloor();
			compile.office((context) -> context.getOfficeArchitect()
					.addOfficeManagedObjectSource("DATA_SOURCE", DatabaseDataSourceManagedObjectSource.class.getName())
					.addOfficeManagedObject("DATA_SOURCE", ManagedObjectScope.THREAD));
			compile.compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}
		CloudFormationTemplate template = collect.getTemplate();
		CloudFormationTemplate.Resource cluster = template.getResources().get("ClusterDatabase");
		assertEquals(DsqlDeployment.CLUSTER_TYPE, cluster.getType());
		assertEquals(Map.of("DeletionProtectionEnabled", true), cluster.getProperties(), "Data protected");
		assertEquals(Set.of(DsqlDeployment.clusterSetting("database")), template.getSettings().keySet());
		assertEquals(1, template.getStatements().size());
		assertEquals(List.of("dsql:DbConnectAdmin"), template.getStatements().get(0).getActions());
		assertEquals(CloudFormationTemplate.getAtt("ClusterDatabase", "ResourceArn"),
				template.getStatements().get(0).getResource(), "This cluster only");

		// The migrations are applied once for each deploy, from the deployment
		AfterDeploymentWork migrate = template.getAfterDeployments().get("MigrateDatabase");
		assertNotNull(migrate, "Should migrate on deploy");
		assertEquals(MigrateDeploymentType.TYPE, migrate.getType());
		assertEquals("database", migrate.getSettings().get(MigrateDeploymentType.SETTING_CLUSTER));
		@SuppressWarnings("unchecked")
		Map<String, Object> scripts = (Map<String, Object>) migrate.getSettings()
				.get(MigrateDeploymentType.SETTING_MIGRATIONS);
		assertEquals(List.of("V1__create_note.sql", "V2__index_note_created.sql"), List.copyOf(scripts.keySet()));
		assertTrue(((String) scripts.get("V2__index_note_created.sql")).contains("CREATE INDEX ASYNC"),
				"Saved as written, for DSQL");
	}

	private static OfficeFloor compile() throws Exception {
		CompileOfficeFloor compile = new CompileOfficeFloor();
		compile.office((context) -> {

			// Data source to DSQL (locally, PostgreSQL)
			OfficeManagedObjectSource dataSource = context.getOfficeArchitect().addOfficeManagedObjectSource(
					"DATA_SOURCE", DatabaseDataSourceManagedObjectSource.class.getName());
			// No endpoint: the application describes its own cluster
			dataSource.addOfficeManagedObject("DATA_SOURCE", ManagedObjectScope.THREAD);

			// JPA, using the data source
			OfficeManagedObjectSource jpa = context.getOfficeArchitect().addOfficeManagedObjectSource("JPA",
					HibernateJpaManagedObjectSource.class.getName());
			jpa.addProperty(JpaManagedObjectSource.PROPERTY_PERSISTENCE_UNIT, "test");
			jpa.addProperty(JpaManagedObjectSource.PROPERTY_DEPENDENCY_TYPE, DependencyType.datasource.name());
			jpa.addOfficeManagedObject("JPA", ManagedObjectScope.THREAD);

			context.addSection("SECTION", NoteSection.class);
		});
		return compile.compileAndOpenOfficeFloor();
	}

	public static class NoteSection {

		static volatile UUID savedId;

		private static volatile Note found;

		public void save(@Parameter String text, EntityManager entityManager) {
			Note note = new Note(text, 3, true, new BigDecimal("1.50"), CREATED);
			entityManager.persist(note);
			savedId = note.getId();
		}

		public void find(@Parameter UUID id, EntityManager entityManager) {
			found = entityManager.find(Note.class, id);
		}
	}

}
