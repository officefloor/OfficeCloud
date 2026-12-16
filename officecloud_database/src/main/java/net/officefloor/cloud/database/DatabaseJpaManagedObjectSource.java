package net.officefloor.cloud.database;

import java.util.Properties;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;
import net.officefloor.jpa.hibernate.HibernateJpaManagedObjectSource;

/**
 * <p>
 * JPA, with Hibernate, on the database.
 * <p>
 * Running in AWS Lambda, Hibernate does not check the tables match the
 * entities, as the release pipeline checked them once it migrated the
 * database, before deploying the code. This shortens the function's cold
 * start. Elsewhere, such as in tests and running locally, the persistence
 * unit's own setting is kept, which checks them with <code>validate</code>.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseJpaManagedObjectSource extends HibernateJpaManagedObjectSource {

	/**
	 * Hibernate's setting for what it does with the schema as it starts.
	 */
	public static final String SCHEMA_ACTION = "hibernate.hbm2ddl.auto";

	/**
	 * Environment variable AWS Lambda sets in every function.
	 */
	public static final String LAMBDA_ENVIRONMENT_VARIABLE = "AWS_LAMBDA_FUNCTION_NAME";

	/**
	 * Obtains the properties for Hibernate.
	 *
	 * @param properties Properties configured.
	 * @param isLambda   Whether running in AWS Lambda.
	 * @return Properties for Hibernate.
	 */
	static Properties configuration(Properties properties, boolean isLambda) {
		if (!isLambda) {
			return properties;
		}
		Properties configuration = new Properties();
		configuration.putAll(properties);
		configuration.setProperty(SCHEMA_ACTION, "none"); // checked by the release pipeline
		return configuration;
	}

	/*
	 * ================= PersistenceFactory ===================
	 */

	@Override
	public EntityManagerFactory createEntityManagerFactory(String persistenceUnitName, DataSource dataSource,
			Properties properties) throws Exception {
		boolean isLambda = System.getenv(LAMBDA_ENVIRONMENT_VARIABLE) != null;
		return super.createEntityManagerFactory(persistenceUnitName, dataSource,
				configuration(properties, isLambda));
	}

}
