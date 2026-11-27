package net.officefloor.cloud.dynamodb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import net.officefloor.cloud.awsemulator.AwsEmulatorExtension;
import net.officefloor.cloud.awsemulator.UsesAwsEmulatorTest;
import net.officefloor.cloud.dynamodb.test.DynamoDbExtension;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.test.managedobject.ManagedObjectLoaderUtil;
import net.officefloor.compile.test.managedobject.ManagedObjectTypeBuilder;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.Parameter;

/**
 * Tests the {@link KeyValueStoreManagedObjectSource}.
 *
 * @author Daniel Sagenschneider
 */
public class KeyValueStoreManagedObjectSourceTest {

	private static final String TABLE = "test-sessions";

	@RegisterExtension
	@Order(1)
	static final AwsEmulatorExtension emulator = new AwsEmulatorExtension();

	@RegisterExtension
	@Order(2)
	static final DynamoDbExtension dynamo = new DynamoDbExtension(emulator).keyValueTable(TABLE);

	@Test
	public void specification() {
		ManagedObjectLoaderUtil.validateSpecification(KeyValueStoreManagedObjectSource.class,
				KeyValueStoreManagedObjectSource.PROPERTY_TABLE, "DynamoDB table");
	}

	@Test
	public void metaData() {
		ManagedObjectTypeBuilder type = ManagedObjectLoaderUtil.createManagedObjectTypeBuilder();
		type.setObjectClass(KeyValueStore.class);
		ManagedObjectLoaderUtil.validateManagedObjectType(type, KeyValueStoreManagedObjectSource.class,
				KeyValueStoreManagedObjectSource.PROPERTY_TABLE, TABLE);
	}

	@UsesAwsEmulatorTest
	public void injectStore() throws Throwable {
		StoreSection.failure = null;
		CompileOfficeFloor compile = new CompileOfficeFloor();
		compile.office((context) -> {
			OfficeManagedObjectSource mos = context.getOfficeArchitect()
					.addOfficeManagedObjectSource("STORE", KeyValueStoreManagedObjectSource.class.getName());
			mos.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_TABLE, TABLE);
			mos.addOfficeManagedObject("STORE", ManagedObjectScope.THREAD);
			context.addSection("SECTION", StoreSection.class);
		});
		try (OfficeFloor officeFloor = compile.compileAndOpenOfficeFloor()) {
			CompileOfficeFloor.invokeProcess(officeFloor, "SECTION.service", "injected");
		}
		assertNull(StoreSection.failure, "Should store: " + StoreSection.failure);

		// Confirm stored in the table
		DynamoDbKeyValueStore store = new DynamoDbKeyValueStore(dynamo.getDynamoDbClient(), TABLE, Clock.systemUTC());
		assertEquals(Optional.of(Map.of("value", "stored")), store.get("injected"));
	}

	public static class StoreSection {

		private static volatile Throwable failure;

		public void service(@Parameter String key, KeyValueStore store) {
			try {
				store.put(key, Map.of("value", "stored"), Instant.now().plus(1, ChronoUnit.HOURS));
			} catch (Throwable ex) {
				failure = ex;
			}
		}
	}

}
