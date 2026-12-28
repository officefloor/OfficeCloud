package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;

import jakarta.persistence.EntityManagerFactory;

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
		assertEquals("false", configuration.getProperty("hibernate.boot.allow_jdbc_metadata_access"),
				"Not connecting as it starts");
		assertEquals("org.hibernate.dialect.PostgreSQLDialect", configuration.getProperty("hibernate.dialect"));
		assertEquals("validate", properties.getProperty(DatabaseJpaManagedObjectSource.SCHEMA_ACTION),
				"Configured properties unchanged");
	}

	/**
	 * Ensures Hibernate starts in Lambda without connecting, as before SnapStart
	 * takes its snapshot.
	 */
	@Test
	public void startsWithoutConnecting() throws Exception {
		DataSource refusing = (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { DataSource.class }, (proxy, method, args) -> {
					if (method.getName().startsWith("getConnection")) {
						throw new SQLException("Should not connect as it starts");
					}
					throw new UnsupportedOperationException(method.getName());
				});
		Properties properties = new Properties();
		properties.setProperty("persistence.unit.name", "test");
		try (EntityManagerFactory factory = new DatabaseJpaManagedObjectSource().createEntityManagerFactory("test",
				refusing, DatabaseJpaManagedObjectSource.configuration(properties, true))) {
			assertNotNull(factory.getMetamodel().entity(Note.class), "Entities known");
		}
	}

	/**
	 * Ensures priming connects once, closing the connection, and only logs a
	 * failure.
	 */
	@Test
	public void primedBeforeSnapshot() throws Exception {
		java.util.List<String> calls = new java.util.ArrayList<>();
		Connection connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { Connection.class }, (proxy, method, args) -> {
					calls.add(method.getName());
					if ("createStatement".equals(method.getName())) {
						return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Statement.class },
								(statement, call, values) -> {
									calls.add(call.getName() + (values == null ? "" : " " + values[0]));
									return "execute".equals(call.getName()) ? Boolean.TRUE : null;
								});
					}
					return null;
				});
		DataSource dataSource = (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { DataSource.class }, (proxy, method, args) -> connection);
		Logger logger = Logger.getAnonymousLogger();
		DatabaseDataSourceManagedObjectSource.prime(dataSource, logger);
		assertEquals(java.util.List.of("createStatement", "execute SELECT 1", "close", "close"), calls);

		// Failing to connect is only logged
		DataSource refusing = (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { DataSource.class }, (proxy, method, args) -> {
					throw new SQLException("Not reachable");
				});
		DatabaseDataSourceManagedObjectSource.prime(refusing, logger);
	}

}
