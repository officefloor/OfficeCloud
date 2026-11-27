package net.officefloor.cloud.dynamodb;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import net.officefloor.compile.test.managedobject.ManagedObjectLoaderUtil;
import net.officefloor.compile.test.managedobject.ManagedObjectTypeBuilder;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Tests the {@link DynamoDbClientManagedObjectSource}.
 *
 * @author Daniel Sagenschneider
 */
public class DynamoDbClientManagedObjectSourceTest {

	private static final String TABLE = "test-direct";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final DynamoDbExtension dynamo = new DynamoDbExtension(emulator).keyValueTable(TABLE);

	@Test
	public void specification() {
		ManagedObjectLoaderUtil.validateSpecification(DynamoDbClientManagedObjectSource.class);
	}

	@Test
	public void metaData() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(DynamoDbClient.class);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, DynamoDbClientManagedObjectSource.class);
	}

	@UsesAwsEmulatorTest
	public void injectClient() throws Throwable {
		ClientSection.tables = null;
		ClientSection.failure = null;
		CompileOfficeFloor compile = new CompileOfficeFloor();
		compile.office((context) -> {
			context.getOfficeArchitect()
					.addOfficeManagedObjectSource("CLIENT", DynamoDbClientManagedObjectSource.class.getName())
					.addOfficeManagedObject("CLIENT", ManagedObjectScope.THREAD);
			context.addSection("SECTION", ClientSection.class);
		});
		try (OfficeFloor officeFloor = compile.compileAndOpenOfficeFloor()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.service", null);
		}
		assertNull(ClientSection.failure, "Should list tables: " + ClientSection.failure);
		assertNotNull(ClientSection.tables, "Should obtain tables");
		assertTrue(ClientSection.tables.contains(TABLE), "Should see table: " + ClientSection.tables);
	}

	public static class ClientSection {

		private static volatile List<String> tables;

		private static volatile Throwable failure;

		public void service(DynamoDbClient client) {
			try {
				tables = client.listTables().tableNames();
			} catch (Throwable ex) {
				failure = ex;
			}
		}
	}

}
