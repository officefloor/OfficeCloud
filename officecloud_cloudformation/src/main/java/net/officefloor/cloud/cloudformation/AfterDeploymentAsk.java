package net.officefloor.cloud.cloudformation;

import java.util.Locale;
import java.util.function.Function;

/**
 * <p>
 * Something an {@link AfterDeploymentType} asks of the person deploying, such
 * as the first administrator's user name and password.
 * <p>
 * Answers are given to the work in memory only, through
 * {@link AfterDeploymentContext#getAnswer(String)}. They are never saved, and a
 * secret answer is never shown or logged.
 *
 * @author Daniel Sagenschneider
 */
public final class AfterDeploymentAsk {

	/**
	 * Prefix of the environment variables that answer without asking, such as
	 * in CI.
	 */
	public static final String VARIABLE_PREFIX = "OFFICECLOUD_";

	private final String name;

	private final String question;

	private final boolean isSecret;

	private final String defaultAnswer;

	private final Function<String, String> check;

	/**
	 * Instantiate.
	 *
	 * @param name          Name of the answer, such as
	 *                      <code>administrator.password</code>.
	 * @param question      Question to show the person, in plain words.
	 * @param isSecret      Whether the answer is secret, so never shown,
	 *                      logged or saved, and asked twice to catch a slip.
	 * @param defaultAnswer Answer when the person gives none, or
	 *                      <code>null</code> for none.
	 * @param check         Checks an answer, giving what is wrong in plain
	 *                      words, never the answer itself, or <code>null</code>
	 *                      when it is acceptable. May be <code>null</code> to
	 *                      accept any answer.
	 */
	public AfterDeploymentAsk(String name, String question, boolean isSecret, String defaultAnswer,
			Function<String, String> check) {
		this.name = name;
		this.question = question;
		this.isSecret = isSecret;
		this.defaultAnswer = defaultAnswer;
		this.check = check;
	}

	/**
	 * Obtains the name of the answer.
	 *
	 * @return Name.
	 */
	public String getName() {
		return this.name;
	}

	/**
	 * Obtains the question to show the person.
	 *
	 * @return Question.
	 */
	public String getQuestion() {
		return this.question;
	}

	/**
	 * Indicates whether the answer is secret.
	 *
	 * @return <code>true</code> if secret.
	 */
	public boolean isSecret() {
		return this.isSecret;
	}

	/**
	 * Obtains the answer when the person gives none.
	 *
	 * @return Default answer, or <code>null</code>.
	 */
	public String getDefaultAnswer() {
		return this.defaultAnswer;
	}

	/**
	 * Checks an answer.
	 *
	 * @param answer Answer.
	 * @return What is wrong in plain words, or <code>null</code> when acceptable.
	 */
	public String check(String answer) {
		return (this.check == null) ? null : this.check.apply(answer);
	}

	/**
	 * Obtains the environment variable that answers without asking.
	 *
	 * @return Variable, such as <code>OFFICECLOUD_ADMINISTRATOR_PASSWORD</code>
	 *         for <code>administrator.password</code>.
	 */
	public String getVariable() {
		return VARIABLE_PREFIX + this.name.replaceAll("[^A-Za-z0-9]", "_").toUpperCase(Locale.ROOT);
	}

	/**
	 * Never shows an answer.
	 */
	@Override
	public String toString() {
		return this.getClass().getSimpleName() + "[" + this.name + "]";
	}

}
