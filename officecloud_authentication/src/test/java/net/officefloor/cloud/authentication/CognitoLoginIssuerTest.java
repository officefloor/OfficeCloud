package net.officefloor.cloud.authentication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Tests the issuers of tokens sign in accepts: AWS's own always, and run
 * locally also AWS Emulator's own address, which some of its releases name in
 * place of AWS's.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoLoginIssuerTest {

	private static final String POOL = "us-east-1_abc";

	private static final String AWS = "https://cognito-idp.us-east-1.amazonaws.com/us-east-1_abc";

	private static final String EMULATOR = "https://127.0.0.1:9297/us-east-1_abc";

	private static CognitoLogin login(String localIssuer) {
		CognitoLogin.Service service = new CognitoLogin.Service(null, POOL, "client", "secret",
				CognitoLogin.getAwsIssuer(POOL));
		service.localIssuer = localIssuer;
		return new CognitoLogin(service, null);
	}

	private static CognitoClaims claims(String issuer) {
		return new CognitoClaims("subject", "alice", issuer, "client", CognitoClaims.ACCESS_TOKEN_USE,
				List.of("admin"));
	}

	@Test
	public void emulatorNamesItsOwnAddress() {
		assertEquals("https://127.0.0.1:9497/us-east-1_abc",
				CognitoLogin.getEmulatorIssuer(URI.create("https://localhost:9497"), POOL));
		assertEquals(EMULATOR, CognitoLogin.getEmulatorIssuer(URI.create("https://127.0.0.1:9297"), POOL));
	}

	@Test
	public void onAwsOnlyAwsIssuer() {
		CognitoLogin login = login(null);
		assertEquals(List.of("admin"), login.checkClaims(claims(AWS)));
		assertThrows(IllegalArgumentException.class, () -> login.checkClaims(claims(EMULATOR)));
	}

	@Test
	public void runLocallyEitherIssuer() {
		CognitoLogin login = login(EMULATOR);
		assertEquals(List.of("admin"), login.checkClaims(claims(AWS)), "As AWS Emulator 1.0.1170 names it");
		assertEquals(List.of("admin"), login.checkClaims(claims(EMULATOR)), "As AWS Emulator 1.0.1244 names it");
		assertThrows(IllegalArgumentException.class,
				() -> login.checkClaims(claims("https://127.0.0.1:9298/us-east-1_abc")), "Another emulator");
		assertThrows(IllegalArgumentException.class,
				() -> login.checkClaims(claims("https://cognito-idp.us-east-1.amazonaws.com/us-east-1_other")),
				"Another pool");
	}

}
