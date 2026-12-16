package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.HashSet;
import java.util.Set;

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
 * <p>
 * The emulator gives each cluster the next of its listener ports, and does not
 * give a port back when its cluster is deleted. Other tests may share the
 * emulator, such as {@link DatabaseJpaTest} whose managed cluster may take the
 * first port, so the cluster's port is found as the one it opened. A port is
 * open when PostgreSQL answers on it, as Docker accepts connections on every
 * published port.
 *
 * @author Daniel Sagenschneider
 */
public class EmulatorDsqlJpaTest {

	@RegisterExtension
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@UsesAwsEmulatorTest
	public void emulatorDsqlCannotYetRunJpa() throws Throwable {

		try (DsqlClient dsql = emulator.client(DsqlClient.builder())) {

			// Create the cluster, as on AWS
			Set<Integer> portsInUse = listeningPorts();
			String id = dsql.createCluster((request) -> request.deletionProtectionEnabled(false)).identifier();
			try {
				GetClusterResponse cluster = dsql.getCluster((request) -> request.identifier(id));
				for (int i = 0; (i < 60) && (cluster.status() != ClusterStatus.ACTIVE); i++) {
					Thread.sleep(500);
					cluster = dsql.getCluster((request) -> request.identifier(id));
				}
				int port = clusterPort(portsInUse);

				// Use JPA against it
				assertCannotYetRunJpa(cluster.endpoint(), port);

			} finally {
				// Free the cluster, as the emulator may be reused
				dsql.deleteCluster((request) -> request.identifier(id));
			}
		}
	}

	/**
	 * Asserts JPA fails with the known gap against the cluster.
	 *
	 * @param endpoint Cluster endpoint.
	 * @param port     Port the cluster listens on.
	 */
	private static void assertCannotYetRunJpa(String endpoint, int port) throws Throwable {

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
				dataSource.addProperty(DatabaseDataSourceManagedObjectSource.PROPERTY_PORT, String.valueOf(port));
				dataSource.addProperty(DatabaseDataSourceManagedObjectSource.PROPERTY_SSL_MODE, "require");
				dataSource.addOfficeManagedObject("DATA_SOURCE", ManagedObjectScope.THREAD);

				OfficeManagedObjectSource jpa = context.getOfficeArchitect().addOfficeManagedObjectSource("JPA",
						HibernateJpaManagedObjectSource.class.getName());
				jpa.addProperty(JpaManagedObjectSource.PROPERTY_PERSISTENCE_UNIT, "create");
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

	/**
	 * Obtains the emulator's listener ports that PostgreSQL answers on.
	 *
	 * @return Listening ports.
	 */
	private static Set<Integer> listeningPorts() {
		Set<Integer> ports = new HashSet<>();
		for (int port = emulator.getFirstListenerPort(); port <= emulator.getLastListenerPort(); port++) {
			try (Socket socket = new Socket()) {
				socket.connect(new InetSocketAddress("127.0.0.1", port), 500);
				socket.setSoTimeout(500);

				// PostgreSQL's SSLRequest, answered with S or N
				DataOutputStream request = new DataOutputStream(socket.getOutputStream());
				request.writeInt(8);
				request.writeInt(80877103);
				request.flush();
				int answer = socket.getInputStream().read();
				if ((answer == 'S') || (answer == 'N')) {
					ports.add(port);
				}
			} catch (IOException ex) {
				// Not listening
			}
		}
		return ports;
	}

	/**
	 * Obtains the port the new cluster opened.
	 *
	 * @param portsInUse Ports listening before the cluster was created.
	 * @return Port of the new cluster.
	 */
	private static int clusterPort(Set<Integer> portsInUse) throws InterruptedException {
		for (int i = 0; i < 20; i++) {
			Set<Integer> ports = listeningPorts();
			ports.removeAll(portsInUse);
			if (ports.size() == 1) {
				return ports.iterator().next();
			}
			Thread.sleep(250);
		}
		return fail("No new listener port for the cluster, of " + emulator.getFirstListenerPort() + " to "
				+ emulator.getLastListenerPort() + ". The emulator may need restarting to free its ports.");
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
