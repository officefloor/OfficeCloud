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
 * database, before deploying the code. Nor does it connect as it starts to
 * learn what the database is, as it is told. So it starts before Lambda's
 * SnapStart takes the function's snapshot, without a connection or the
 * database, which on the first deploy is not yet migrated. Elsewhere, such as in tests and running locally, the persistence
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
	 * Major version of PostgreSQL that DSQL answers as.
	 */
	public static final String POSTGRESQL_MAJOR_VERSION = "16";

	/**
	 * Indicates whether running in AWS Lambda.
	 *
	 * @return <code>true</code> if in AWS Lambda.
	 */
	public static boolean isLambda() {
		return System.getenv(LAMBDA_ENVIRONMENT_VARIABLE) != null;
	}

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

		// Told what the database is, so not connecting as it starts
		configuration.setProperty("hibernate.boot.allow_jdbc_metadata_access", "false");
		configuration.setProperty("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect");
		configuration.setProperty("jakarta.persistence.database-product-name", "PostgreSQL");
		configuration.setProperty("jakarta.persistence.database-major-version", POSTGRESQL_MAJOR_VERSION);
		return configuration;
	}

	/*
	 * ================= PersistenceFactory ===================
	 */

	@Override
	public EntityManagerFactory createEntityManagerFactory(String persistenceUnitName, DataSource dataSource,
			Properties properties) throws Exception {
		return super.createEntityManagerFactory(persistenceUnitName, dataSource,
				configuration(properties, isLambda()));
	}

}
