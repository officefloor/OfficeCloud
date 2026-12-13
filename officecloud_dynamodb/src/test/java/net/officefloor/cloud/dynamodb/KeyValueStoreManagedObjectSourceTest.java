package net.officefloor.cloud.dynamodb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.test.managedobject.ManagedObjectLoaderUtil;
import net.officefloor.compile.test.managedobject.ManagedObjectTypeBuilder;
import net.officefloor.compile.test.officefloor.CompileOfficeFloor;
import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.Parameter;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;
import software.amazon.awssdk.services.dynamodb.model.TableDescription;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import net.officefloor.cloud.cloudformation.CloudFormationTemplate;
import net.officefloor.cloud.cloudformation.AwsDeployment;
import java.util.List;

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

		// Confirm the compile described the table, and it was deployed, named
		// after the stack, so tables of applications never clash
		String deployed = emulator.getDeployment().getSetting(DynamoDbKeyValueStore.tableSetting(TABLE));
		assertTrue(deployed.endsWith("-" + TABLE), "Named after the stack: " + deployed);
		try (DynamoDbClient client = emulator.client(DynamoDbClient.builder())) {
			DynamoDbKeyValueStore store = new DynamoDbKeyValueStore(client, deployed, Clock.systemUTC());
			assertEquals(Optional.of(Map.of("value", "stored")), store.get("injected"));
			TableDescription table = client.describeTable((request) -> request.tableName(deployed)).table();
			assertEquals(5L, table.provisionedThroughput().readCapacityUnits());
			assertEquals(5L, table.provisionedThroughput().writeCapacityUnits());
			assertEquals(TimeToLiveStatus.ENABLED, client.describeTimeToLive((request) -> request.tableName(deployed))
					.timeToLiveDescription().timeToLiveStatus());
		}
	}

	@Test
	public void describesTableWhileCompiling() throws Throwable {
		AwsDeployment previous = AwsDeployment.getCurrent().orElse(null);
		AwsDeployment collect = new AwsDeployment(null, null); // only collect, no AWS
		AwsDeployment.setCurrent(collect);
		try {
			CompileOfficeFloor compile = new CompileOfficeFloor();
			compile.office((context) -> {
				OfficeManagedObjectSource mos = context.getOfficeArchitect()
						.addOfficeManagedObjectSource("STORE", KeyValueStoreManagedObjectSource.class.getName());
				mos.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_TABLE, "compiled-table");
				mos.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_READ_CAPACITY, "3");
				mos.addOfficeManagedObject("STORE", ManagedObjectScope.THREAD);
				context.addSection("SECTION", StoreSection.class);
			});
			compile.compileOfficeFloor();
		} finally {
			AwsDeployment.setCurrent(previous);
		}

		// Table and least access, from configuration alone
		CloudFormationTemplate template = collect.getTemplate();
		CloudFormationTemplate.Resource table = template.getResources().get("TableCompiledTable");
		assertEquals("AWS::DynamoDB::Table", table.getType());
		assertEquals(CloudFormationTemplate.sub("${AWS::StackName}-compiled-table"), table.getProperties().get("TableName"));
		assertEquals(Map.of(DynamoDbKeyValueStore.tableSetting("compiled-table"), CloudFormationTemplate.ref("TableCompiledTable")),
				template.getSettings());
		assertEquals("PROVISIONED", table.getProperties().get("BillingMode"));
		assertEquals(Map.of("ReadCapacityUnits", 3L, "WriteCapacityUnits", 5L),
				table.getProperties().get("ProvisionedThroughput"));
		assertEquals(Map.of("AttributeName", "expiresAt", "Enabled", true),
				table.getProperties().get("TimeToLiveSpecification"));
		assertEquals(1, template.getStatements().size());
		assertEquals(List.of("dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:DeleteItem"),
				template.getStatements().get(0).getActions());
		assertEquals(CloudFormationTemplate.getAtt("TableCompiledTable", "Arn"),
				template.getStatements().get(0).getResource());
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
