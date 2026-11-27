package net.officefloor.cloud.database;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLFeatureNotSupportedException;

import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;

/**
 * Tests the {@link DsqlDataSource} tokens. Tokens are signed locally, so no
 * server is needed.
 *
 * @author Daniel Sagenschneider
 */
public class DsqlDataSourceTest {

	private static final String ENDPOINT = "abc123.dsql.us-east-1.on.aws";

	private static DsqlDataSource dataSource(String username) {
		return new DsqlDataSource(new PGSimpleDataSource(), ENDPOINT, username,
				StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIDEXAMPLE", "example-secret")),
				Region.US_EAST_1);
	}

	@Test
	public void adminToken() {
		String token = dataSource(DsqlDataSource.ADMIN_USERNAME).createToken();
		assertTrue(token.startsWith(ENDPOINT), "Token should be for the endpoint");
		assertTrue(token.contains("Action=DbConnectAdmin"), "Should be admin token");
		assertTrue(token.contains("X-Amz-Signature="), "Should be signed");
	}

	@Test
	public void userToken() {
		String token = dataSource("app").createToken();
		assertTrue(token.contains("Action=DbConnect&") || token.endsWith("Action=DbConnect"),
				"Should be user token: " + token.substring(0, Math.min(80, token.length())));
		assertFalse(token.contains("DbConnectAdmin"), "Should not be admin token");
	}

	@Test
	public void freshTokenEachConnection() throws Exception {
		DsqlDataSource dataSource = dataSource(DsqlDataSource.ADMIN_USERNAME);
		String first = dataSource.createToken();
		Thread.sleep(1100); // signing time is to the second
		assertFalse(first.equals(dataSource.createToken()), "Should make a new token each time");
	}

	@Test
	public void noPasswords() {
		assertThrows(SQLFeatureNotSupportedException.class,
				() -> dataSource(DsqlDataSource.ADMIN_USERNAME).getConnection("admin", "password"));
	}

	@Test
	public void toStringHasNoToken() {
		String text = dataSource(DsqlDataSource.ADMIN_USERNAME).toString();
		assertFalse(text.contains("Signature"), "Should not show token: " + text);
	}

}
