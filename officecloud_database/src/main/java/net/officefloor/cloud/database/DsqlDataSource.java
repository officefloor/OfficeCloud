package net.officefloor.cloud.database;

import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.postgresql.ds.PGSimpleDataSource;

import software.amazon.awssdk.identity.spi.AwsCredentialsIdentity;
import software.amazon.awssdk.identity.spi.IdentityProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dsql.DsqlUtilities;

/**
 * <p>
 * {@link DataSource} connecting to Aurora DSQL.
 * <p>
 * Each new connection signs in with a fresh IAM token made by the AWS SDK. No
 * password is stored. The token is never logged.
 *
 * @author Daniel Sagenschneider
 */
public class DsqlDataSource implements DataSource {

	/**
	 * Name of the DSQL administrator role. It uses the admin token.
	 */
	public static final String ADMIN_USERNAME = "admin";

	/**
	 * PostgreSQL {@link DataSource}.
	 */
	private final PGSimpleDataSource postgres;

	/**
	 * Cluster endpoint, as named in the token.
	 */
	private final String endpoint;

	/**
	 * User name.
	 */
	private final String username;

	/**
	 * {@link Region}.
	 */
	private final Region region;

	/**
	 * {@link DsqlUtilities} to make tokens.
	 */
	private final DsqlUtilities tokens;

	/**
	 * Instantiate.
	 *
	 * @param postgres            PostgreSQL {@link DataSource}, configured with
	 *                            the server, port, database and TLS.
	 * @param endpoint            Cluster endpoint, as named in the token.
	 * @param username            User name.
	 * @param credentialsProvider Provider of the AWS credentials.
	 * @param region              {@link Region}.
	 */
	public DsqlDataSource(PGSimpleDataSource postgres, String endpoint, String username,
			IdentityProvider<? extends AwsCredentialsIdentity> credentialsProvider, Region region) {
		this.postgres = postgres;
		this.endpoint = endpoint;
		this.username = username;
		this.region = region;
		this.tokens = DsqlUtilities.builder().credentialsProvider(credentialsProvider).region(region).build();
	}

	/**
	 * Makes a token to sign in.
	 *
	 * @return Token.
	 */
	String createToken() {
		if (ADMIN_USERNAME.equals(this.username)) {
			return this.tokens
					.generateDbConnectAdminAuthToken((request) -> request.hostname(this.endpoint).region(this.region));
		}
		return this.tokens.generateDbConnectAuthToken((request) -> request.hostname(this.endpoint).region(this.region));
	}

	/*
	 * ======================= DataSource ===========================
	 */

	@Override
	public Connection getConnection() throws SQLException {
		return this.postgres.getConnection(this.username, this.createToken());
	}

	@Override
	public Connection getConnection(String username, String password) throws SQLException {
		throw new SQLFeatureNotSupportedException("DSQL signs in with IAM tokens, not passwords");
	}

	@Override
	public PrintWriter getLogWriter() throws SQLException {
		return this.postgres.getLogWriter();
	}

	@Override
	public void setLogWriter(PrintWriter out) throws SQLException {
		this.postgres.setLogWriter(out);
	}

	@Override
	public void setLoginTimeout(int seconds) throws SQLException {
		this.postgres.setLoginTimeout(seconds);
	}

	@Override
	public int getLoginTimeout() throws SQLException {
		return this.postgres.getLoginTimeout();
	}

	@Override
	public Logger getParentLogger() throws SQLFeatureNotSupportedException {
		return this.postgres.getParentLogger();
	}

	@Override
	public <T> T unwrap(Class<T> iface) throws SQLException {
		if (iface.isInstance(this)) {
			return iface.cast(this);
		}
		throw new SQLException("Not a wrapper for " + iface.getName());
	}

	@Override
	public boolean isWrapperFor(Class<?> iface) throws SQLException {
		return iface.isInstance(this);
	}

	/*
	 * ======================= Object ===========================
	 */

	@Override
	public String toString() {
		return "DsqlDataSource[" + this.username + "@" + this.endpoint + "]";
	}

}
