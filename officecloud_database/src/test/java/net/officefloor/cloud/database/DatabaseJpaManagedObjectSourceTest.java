package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Properties;

import org.junit.jupiter.api.Test;

/**
 * Tests {@link DatabaseJpaManagedObjectSource} checks the tables everywhere but
 * AWS Lambda.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseJpaManagedObjectSourceTest {

	@Test
	public void keepsSettingOutsideLambda() {
		Properties properties = new Properties();
		properties.setProperty("persistence.unit.name", "app");
		assertSame(properties, DatabaseJpaManagedObjectSource.configuration(properties, false));
	}

	@Test
	public void noCheckInLambda() {
		Properties properties = new Properties();
		properties.setProperty("persistence.unit.name", "app");
		properties.setProperty(DatabaseJpaManagedObjectSource.SCHEMA_ACTION, "validate");
		Properties configuration = DatabaseJpaManagedObjectSource.configuration(properties, true);
		assertEquals("none", configuration.getProperty(DatabaseJpaManagedObjectSource.SCHEMA_ACTION));
		assertEquals("app", configuration.getProperty("persistence.unit.name"));
		assertEquals("validate", properties.getProperty(DatabaseJpaManagedObjectSource.SCHEMA_ACTION),
				"Configured properties unchanged");
	}

}
