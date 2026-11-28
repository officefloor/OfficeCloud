package net.officefloor.cloud.email;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * <p>
 * An email to send. Create with {@link #builder()}.
 * <p>
 * Its <code>toString</code> shows no addresses or content, as both are
 * personal details.
 *
 * @author Daniel Sagenschneider
 */
public final class Email {

	/**
	 * Creates a {@link Builder}.
	 *
	 * @return {@link Builder}.
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Builds an {@link Email}.
	 */
	public static final class Builder {

		private final List<String> to = new ArrayList<>();

		private final List<String> cc = new ArrayList<>();

		private final List<String> bcc = new ArrayList<>();

		private final List<String> replyTo = new ArrayList<>();

		private String subject;

		private String text;

		private String html;

		private Builder() {
		}

		/**
		 * Adds recipients.
		 *
		 * @param addresses Addresses.
		 * @return <code>this</code>.
		 */
		public Builder to(String... addresses) {
			add(this.to, addresses);
			return this;
		}

		/**
		 * Adds copied recipients.
		 *
		 * @param addresses Addresses.
		 * @return <code>this</code>.
		 */
		public Builder cc(String... addresses) {
			add(this.cc, addresses);
			return this;
		}

		/**
		 * Adds blind copied recipients.
		 *
		 * @param addresses Addresses.
		 * @return <code>this</code>.
		 */
		public Builder bcc(String... addresses) {
			add(this.bcc, addresses);
			return this;
		}

		/**
		 * Adds addresses replies go to, in place of the sending address.
		 *
		 * @param addresses Addresses.
		 * @return <code>this</code>.
		 */
		public Builder replyTo(String... addresses) {
			add(this.replyTo, addresses);
			return this;
		}

		/**
		 * Specifies the subject.
		 *
		 * @param subject Subject.
		 * @return <code>this</code>.
		 */
		public Builder subject(String subject) {
			this.subject = subject;
			return this;
		}

		/**
		 * Specifies the plain text body.
		 *
		 * @param text Plain text body.
		 * @return <code>this</code>.
		 */
		public Builder text(String text) {
			this.text = text;
			return this;
		}

		/**
		 * Specifies the HTML body. Also give a plain text body, for mail readers
		 * that do not show HTML.
		 *
		 * @param html HTML body.
		 * @return <code>this</code>.
		 */
		public Builder html(String html) {
			this.html = html;
			return this;
		}

		/**
		 * Builds the {@link Email}.
		 *
		 * @return {@link Email}.
		 * @throws IllegalArgumentException If no recipient, subject or body.
		 */
		public Email build() throws IllegalArgumentException {
			if (this.to.isEmpty() && this.cc.isEmpty() && this.bcc.isEmpty()) {
				throw new IllegalArgumentException("Email needs a recipient");
			}
			if ((this.subject == null) || this.subject.isBlank()) {
				throw new IllegalArgumentException("Email needs a subject");
			}
			if (((this.text == null) || this.text.isEmpty()) && ((this.html == null) || this.html.isEmpty())) {
				throw new IllegalArgumentException("Email needs a text or HTML body");
			}
			return new Email(this);
		}

		private static void add(List<String> list, String... addresses) {
			for (String address : addresses) {
				if ((address == null) || (address.isBlank()) || (address.indexOf('@') <= 0)
						|| address.contains("\r") || address.contains("\n")) {
					throw new IllegalArgumentException("Not an email address");
				}
				list.add(address.trim());
			}
		}
	}

	private final List<String> to;

	private final List<String> cc;

	private final List<String> bcc;

	private final List<String> replyTo;

	private final String subject;

	private final String text;

	private final String html;

	private Email(Builder builder) {
		this.to = Collections.unmodifiableList(new ArrayList<>(builder.to));
		this.cc = Collections.unmodifiableList(new ArrayList<>(builder.cc));
		this.bcc = Collections.unmodifiableList(new ArrayList<>(builder.bcc));
		this.replyTo = Collections.unmodifiableList(new ArrayList<>(builder.replyTo));
		this.subject = builder.subject;
		this.text = builder.text;
		this.html = builder.html;
	}

	public List<String> getTo() {
		return this.to;
	}

	public List<String> getCc() {
		return this.cc;
	}

	public List<String> getBcc() {
		return this.bcc;
	}

	public List<String> getReplyTo() {
		return this.replyTo;
	}

	public String getSubject() {
		return this.subject;
	}

	/**
	 * Obtains the plain text body.
	 *
	 * @return Plain text body, or <code>null</code> if none.
	 */
	public String getText() {
		return this.text;
	}

	/**
	 * Obtains the HTML body.
	 *
	 * @return HTML body, or <code>null</code> if none.
	 */
	public String getHtml() {
		return this.html;
	}

	@Override
	public String toString() {
		return "Email[" + (this.to.size() + this.cc.size() + this.bcc.size()) + " recipients, ****]";
	}

}
