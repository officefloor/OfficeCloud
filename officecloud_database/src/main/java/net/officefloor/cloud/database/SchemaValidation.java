package net.officefloor.cloud.database;

import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import javax.sql.DataSource;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import net.officefloor.cloud.database.MigrationException.Reason;

/**
 * Checks the application's entities match the tables, with Hibernate's
 * <code>validate</code>, as the release pipeline does once it has migrated the
 * database and before it deploys the code. JPA is called through the
 * application's {@link ClassLoader}, so its own Hibernate checks, as the
 * deployer's class path may have none.
 *
 * @author Daniel Sagenschneider
 */
public class SchemaValidation {

	/**
	 * Location of the persistence units on the class path.
	 */
	public static final String PERSISTENCE_XML = "META-INF/persistence.xml";

	/**
	 * Obtains the names of the persistence units on the class path.
	 *
	 * @param classLoader {@link ClassLoader}.
	 * @return Names of the persistence units, in the order found.
	 * @throws Exception If fails to read them.
	 */
	public static List<String> persistenceUnits(ClassLoader classLoader) throws Exception {
		Set<String> units = new LinkedHashSet<>();
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setNamespaceAware(true);
		factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		DocumentBuilder builder = factory.newDocumentBuilder();
		for (URL url : Collections.list(classLoader.getResources(PERSISTENCE_XML))) {
			try (InputStream content = url.openStream()) {
				NodeList found = builder.parse(content).getElementsByTagNameNS("*", "persistence-unit");
				for (int i = 0; i < found.getLength(); i++) {
					units.add(((Element) found.item(i)).getAttribute("name"));
				}
			}
		}
		return new ArrayList<>(units);
	}

	/**
	 * Checks each persistence unit's entities match the tables.
	 *
	 * @param dataSource  {@link DataSource} to the migrated database.
	 * @param classLoader {@link ClassLoader} of the application.
	 * @param progress    Receives progress, in plain words.
	 * @return Names of the persistence units checked.
	 * @throws MigrationException As <code>schema_not_valid</code>, if a unit's
	 *                            entities do not match the tables.
	 * @throws Exception          If fails to check.
	 */
	public static List<String> validate(DataSource dataSource, ClassLoader classLoader, Consumer<String> progress)
			throws Exception {
		List<String> units = persistenceUnits(classLoader);
		if (units.isEmpty()) {
			return units;
		}

		// JPA of the application, as the deployer's own class path may have none
		Method create = classLoader.loadClass("jakarta.persistence.Persistence").getMethod("createEntityManagerFactory",
				String.class, Map.class);
		Thread thread = Thread.currentThread();
		ClassLoader previous = thread.getContextClassLoader();
		thread.setContextClassLoader(classLoader);
		try {
			for (String unit : units) {
				progress.accept("Checking the entities of " + unit + " match the database");
				Map<String, Object> configuration = Map.of("hibernate.connection.datasource", dataSource,
						DatabaseJpaManagedObjectSource.SCHEMA_ACTION, "validate");
				Object factory;
				try {
					factory = create.invoke(null, unit, configuration);
				} catch (InvocationTargetException ex) {
					Throwable cause = ex.getCause();
					throw new MigrationException(Reason.SCHEMA_NOT_VALID, null,
							"The entities of " + unit + " do not match the database: " + reason(cause)
									+ ". Write a migration making the tables match the entities",
							cause);
				}
				factory.getClass().getMethod("close").invoke(factory);
			}
		} finally {
			thread.setContextClassLoader(previous);
		}
		return units;
	}

	/**
	 * Obtains the deepest message, which says what does not match.
	 */
	private static String reason(Throwable ex) {
		String message = ex.getMessage();
		for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
			if (cause.getMessage() != null) {
				message = cause.getMessage();
			}
		}
		return message;
	}

	/**
	 * All access via static methods.
	 */
	private SchemaValidation() {
	}

}
