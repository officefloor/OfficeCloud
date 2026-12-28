package net.officefloor.cloud.cloudformation;

/**
 * A message the application sent a person while running locally, such as an
 * email, caught by a {@link LocalStandInType} so nobody received it.
 *
 * @param id      Id, different for each message of the run.
 * @param kind    Kind of message, such as {@link #EMAIL}, so other ways of
 *                reaching a person join the same list.
 * @param to      Who it is to, as the person would read it.
 * @param from    Who it is from. May be <code>null</code> when not known
 *                locally.
 * @param subject Subject. May be <code>null</code> for a kind without one.
 * @param sent    When it was sent, in milliseconds since the epoch.
 * @param text    Its words. May be <code>null</code> when it has only HTML.
 * @param html    Its HTML. May be <code>null</code>.
 * @author Daniel Sagenschneider
 */
public record LocalMessage(String id, String kind, String to, String from, String subject, long sent, String text,
		String html) {

	/**
	 * Kind of an email.
	 */
	public static final String EMAIL = "email";

	/**
	 * Never the content, as it may hold a code.
	 */
	@Override
	public String toString() {
		return "LocalMessage[" + this.kind + " " + this.id + "]";
	}

}
