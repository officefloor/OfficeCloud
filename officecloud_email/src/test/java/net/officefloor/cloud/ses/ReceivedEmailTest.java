package net.officefloor.cloud.ses;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import net.officefloor.cloud.ses.test.ReceivedEmail;

/**
 * Tests reading received email.
 *
 * @author Daniel Sagenschneider
 */
public class ReceivedEmailTest {

	@Test
	public void encodedWordsAndParts() {
		String raw = "From: app@example.com\r\nTo: a@example.com\r\nSubject: =?UTF-8?B?Q2Fmw6kg4pyT?=\r\n"
				+ "Content-Type: multipart/alternative; boundary=\"b1\"\r\n\r\n--b1\r\n"
				+ "Content-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n"
				+ "Caf=C3=A9 =E2=9C=93 long =\r\nline\r\n--b1\r\n"
				+ "Content-Type: text/html; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n"
				+ "PHA+SGk8L3A+\r\n--b1--\r\n";
		ReceivedEmail email = new ReceivedEmail(raw);
		assertEquals("Café ✓", email.getSubject());
		assertEquals("Café ✓ long line", email.getText());
		assertEquals("<p>Hi</p>", email.getHtml());
	}

	@Test
	public void plainMessage() {
		ReceivedEmail email = new ReceivedEmail(
				"From: app@example.com\nSubject: =?UTF-8?Q?Hello_there?=\nContent-Type: text/plain\n\nBody");
		assertEquals("Hello there", email.getSubject());
		assertEquals("Body", email.getText());
	}

}
