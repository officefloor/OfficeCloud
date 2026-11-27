package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.jpa.JpaManagedObjectSource;
import net.officefloor.jpa.JpaManagedObjectSource.DependencyType;
import net.officefloor.jpa.hibernate.HibernateJpaManagedObjectSource;
import software.amazon.awssdk.services.dsql.DsqlClient;
import software.amazon.awssdk.services.dsql.model.ClusterStatus;
import software.amazon.awssdk.services.dsql.model.GetClusterResponse;

/**
 * <p>
 * Watches whether AWS Emulator's DSQL can run JPA.
 * <p>
 * It cannot yet: the endpoint serves only PostgreSQL's simple query protocol,
 * so JDBC parameters are refused (aws/aws-emulator#698 and #699). This test
 * passes while that is so. When it
 * fails, the emulator has been fixed: switch {@link LocalDatabaseExtension} to
 * the emulator's DSQL cluster and remove this test.
 *
 * @author Daniel Sagenschneider
 */
public class EmulatorDsqlJpaTest {

	@RegisterExtension
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@UsesAwsEmulatorTest
	public void emulatorDsqlCannotYetRunJpa() throws Throwable {

		// Create the cluster, as on AWS
		GetClusterResponse cluster;
		try (DsqlClient dsql = emulator.client(DsqlClient.builder())) {
			String id = dsql.createCluster((request) -> request.deletionProtectionEnabled(false)).identifier();
			cluster = dsql.getCluster((request) -> request.identifier(id));
			for (int i = 0; (i < 60) && (cluster.status() != ClusterStatus.ACTIVE); i++) {
				Thread.sleep(500);
				cluster = dsql.getCluster((request) -> request.identifier(id));
			}
		}
		final String endpoint = cluster.endpoint();

		// Use JPA against it, with tokens from the emulator's keys
		DatabaseJpaTest.NoteSection.savedId = null;
		DatabaseConnect.setAwsDetails(
				new DatabaseConnect.AwsDetails(emulator.getCredentialsProvider(), emulator.getRegion()));
		try {
			CompileOfficeFloor compile = new CompileOfficeFloor();
			compile.office((context) -> {
				OfficeManagedObjectSource dataSource = context.getOfficeArchitect().addOfficeManagedObjectSource(
						"DATA_SOURCE", DatabaseDataSourceManagedObjectSource.class.getName());
				dataSource.addProperty(DatabaseDataSourceManagedObjectSource.PROPERTY_ENDPOINT, endpoint);
				// First cluster takes the first resource endpoint port
				dataSource.addProperty(DatabaseDataSourceManagedObjectSource.PROPERTY_PORT,
						String.valueOf(emulator.getFirstListenerPort()));
				dataSource.addProperty(DatabaseDataSourceManagedObjectSource.PROPERTY_SSL_MODE, "require");
				dataSource.addOfficeManagedObject("DATA_SOURCE", ManagedObjectScope.THREAD);

				OfficeManagedObjectSource jpa = context.getOfficeArchitect().addOfficeManagedObjectSource("JPA",
						HibernateJpaManagedObjectSource.class.getName());
				jpa.addProperty(JpaManagedObjectSource.PROPERTY_PERSISTENCE_UNIT, "test");
				jpa.addProperty(JpaManagedObjectSource.PROPERTY_DEPENDENCY_TYPE, DependencyType.datasource.name());
				jpa.addOfficeManagedObject("JPA", ManagedObjectScope.THREAD);

				context.addSection("SECTION", DatabaseJpaTest.NoteSection.class);
			});
			try (OfficeFloor officeFloor = compile.compileAndOpenOfficeFloor()) {
				CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.save", "emulator note");
			}
			if (DatabaseJpaTest.NoteSection.savedId != null) {
				fail("AWS Emulator's DSQL now runs JPA. Switch LocalDatabaseExtension to it and remove this test.");
			}
		} catch (Throwable ex) {
			assertTrue(causeChainContains(ex, "simple query protocol"),
					"Expected the known simple query protocol gap, but failed differently: " + ex);
		} finally {
			DatabaseConnect.setAwsDetails(null);
		}
	}

	private static boolean causeChainContains(Throwable ex, String text) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if ((cause.getMessage() != null) && cause.getMessage().contains(text)) {
				return true;
			}
			for (Throwable suppressed : cause.getSuppressed()) {
				if (causeChainContains(suppressed, text)) {
					return true;
				}
			}
		}
		return false;
	}

}
