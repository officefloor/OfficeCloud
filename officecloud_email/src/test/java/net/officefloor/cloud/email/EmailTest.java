package net.officefloor.cloud.email;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Tests the {@link Email}.
 *
 * @author Daniel Sagenschneider
 */
public class EmailTest {

	@Test
	public void build() {
		Email email = Email.builder().to("a@example.com").cc("b@example.com").bcc("c@example.com")
				.replyTo("d@example.com").subject("Subject").text("Text").html("<p>HTML</p>").build();
		assertEquals(List.of("a@example.com"), email.getTo());
		assertEquals(List.of("b@example.com"), email.getCc());
		assertEquals(List.of("c@example.com"), email.getBcc());
		assertEquals(List.of("d@example.com"), email.getReplyTo());
		assertEquals("Subject", email.getSubject());
		assertEquals("Text", email.getText());
		assertEquals("<p>HTML</p>", email.getHtml());
	}

	@Test
	public void needsRecipientSubjectAndBody() {
		assertThrows(IllegalArgumentException.class, () -> Email.builder().subject("S").text("T").build());
		assertThrows(IllegalArgumentException.class, () -> Email.builder().to("a@example.com").text("T").build());
		assertThrows(IllegalArgumentException.class, () -> Email.builder().to("a@example.com").subject("S").build());
		Email.builder().bcc("a@example.com").subject("S").html("<p>H</p>").build();
	}

	@Test
	public void refusesBadAddresses() {
		assertThrows(IllegalArgumentException.class, () -> Email.builder().to("not an address"));
		assertThrows(IllegalArgumentException.class, () -> Email.builder().to("@example.com"));
		assertThrows(IllegalArgumentException.class, () -> Email.builder().to("a@example.com\r\nBcc: x@evil.example"));
		assertThrows(IllegalArgumentException.class, () -> Email.builder().cc((String) null));
	}

	@Test
	public void toStringShowsNoDetails() {
		String text = Email.builder().to("private@example.com").subject("Secret subject").text("Secret body").build()
				.toString();
		assertFalse(text.contains("private"));
		assertFalse(text.contains("Secret"));
	}

}
