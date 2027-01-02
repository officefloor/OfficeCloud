package net.officefloor.cloud.cloudformation;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * <p>
 * Work an application does regularly, such as checking payments each hour. The
 * work is an endpoint of the application, sent a <code>POST</code> each time it
 * is due. So the application has no timer, and a test does the work by calling
 * the endpoint.
 * <p>
 * On AWS, an EventBridge rule calls the application's function with an event
 * naming the path, which the function turns into the request. Run locally, a
 * timer sends the same event. A path of a schedule is refused to all else, so the
 * endpoint needs no check of who called.
 * <p>
 * AWS calls at least once, and again when the work fails, by answering other
 * than success. So the work must do no harm when done twice, and must end within
 * the function's timeout.
 *
 * @author Daniel Sagenschneider
 */
public class Schedules implements ModelPart {

	/**
	 * Id the part is saved under.
	 */
	public static final String PART_ID = "schedules";

	/**
	 * Start of the path of all work on a schedule.
	 */
	public static final String PATH = "/api/schedule/";

	/**
	 * Field of the event holding the path of the work due. The event of a request
	 * never has it, as its fields are AWS's own.
	 */
	public static final String EVENT_FIELD = "officecloudSchedule";

	/**
	 * Most times a path is decoded to find where it leads.
	 */
	private static final int MAX_DECODES = 5;

	/**
	 * Indicates if the path may be of work on a schedule.
	 *
	 * @param path Path, without a query.
	 * @return <code>true</code> if of a schedule, and written plainly.
	 */
	public static boolean isSchedulePath(String path) {
		return (path != null) && path.startsWith(PATH)
				&& path.substring(PATH.length()).matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*");
	}

	/**
	 * Indicates if a request from outside leads to a path of a schedule, however
	 * it is written, so is to be refused.
	 *
	 * @param path Path of the request, as sent.
	 * @return <code>true</code> if to refuse.
	 */
	public static boolean isRefused(String path) {
		String plain = path;
		for (int i = 0; plain.indexOf('%') >= 0; i++) {
			String decoded;
			try {
				decoded = URLDecoder.decode(plain.replace("+", "%2B"), StandardCharsets.UTF_8);
			} catch (IllegalArgumentException ex) {
				break; // not encoded, so as it is
			}
			if (decoded.equals(plain)) {
				break;
			}
			if (i >= MAX_DECODES) {
				return true; // nobody writes a path so
			}
			plain = decoded;
		}
		Deque<String> segments = new ArrayDeque<>();
		for (String segment : plain.replace('\\', '/').split("/")) {
			int parameters = segment.indexOf(';');
			segment = ((parameters < 0) ? segment : segment.substring(0, parameters)).trim();
			if ("..".equals(segment)) {
				segments.pollLast();
			} else if (!segment.isEmpty() && !".".equals(segment)) {
				segments.addLast(segment);
			}
		}
		return ("/" + String.join("/", segments) + "/").toLowerCase(Locale.ROOT).startsWith(PATH);
	}

	/**
	 * Obtains the {@link Schedules} of the template.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 * @return {@link Schedules}.
	 */
	public static Schedules of(CloudFormationTemplate template) {
		Schedules schedules = template.part(Schedules.class, Schedules::new);
		template.beforeWrite(PART_ID, (complete) -> complete.part(Schedules.class, Schedules::new).write(complete));
		return schedules;
	}

	/**
	 * Has the application's endpoint called regularly.
	 *
	 * @param template {@link CloudFormationTemplate}.
	 * @param path     Path of the endpoint, such as
	 *                 <code>/api/schedule/payments/check</code>.
	 * @param interval Time between calls, in whole minutes, from a minute to a
	 *                 year.
	 * @throws IllegalArgumentException If not the path or interval of a schedule.
	 * @throws IllegalStateException    If already called at another interval.
	 */
	public static void every(CloudFormationTemplate template, String path, Duration interval)
			throws IllegalArgumentException, IllegalStateException {
		if (!isSchedulePath(path)) {
			throw new IllegalArgumentException("Path " + path + " of a schedule must start with " + PATH
					+ ", followed by letters, digits, hyphens and underscores, such as " + PATH + "reminders");
		}
		if (!interval.equals(Duration.ofMinutes(interval.toMinutes())) || (interval.toMinutes() < 1)
				|| (interval.toDays() > 365)) {
			throw new IllegalArgumentException(
					"Schedule of " + path + " must be in whole minutes, from a minute to a year");
		}
		of(template).add(template.getComponent(), path, interval);
	}

	/**
	 * An endpoint called regularly.
	 *
	 * @param component Component it is of, or <code>null</code>.
	 * @param path      Path.
	 * @param interval  Time between calls.
	 */
	public static record Schedule(String component, String path, Duration interval) {

		/**
		 * @return Interval as AWS writes it, such as <code>rate(1 hour)</code>.
		 */
		String rate() {
			long minutes = this.interval.toMinutes();
			long count = minutes;
			String unit = "minute";
			if ((minutes % (24 * 60)) == 0) {
				count = minutes / (24 * 60);
				unit = "day";
			} else if ((minutes % 60) == 0) {
				count = minutes / 60;
				unit = "hour";
			}
			return "rate(" + count + " " + unit + ((count == 1) ? "" : "s") + ")";
		}
	}

	/**
	 * What takes the calls of a component.
	 */
	private static record Target(String component, String aliasId, String ruleName) {
	}

	private final List<Schedule> schedules = new ArrayList<>();

	private final List<Target> targets = new ArrayList<>();

	private Schedules() {
	}

	private synchronized void add(String component, String path, Duration interval) {
		for (Schedule existing : this.schedules) {
			if (existing.path.equals(path) && Objects.equals(existing.component, component)) {
				if (!existing.interval.equals(interval)) {
					throw new IllegalStateException("Path " + path + " is on two schedules");
				}
				return; // same described again
			}
		}
		this.schedules.add(new Schedule(component, path, interval));
	}

	/**
	 * Specifies the function that takes the calls of its component. Nothing is
	 * added unless the component has work on a schedule.
	 *
	 * @param component Component, or <code>null</code>.
	 * @param aliasId   Logical id of the function's alias to call.
	 * @param ruleName  Start of the name of each rule, as for
	 *                  {@link CloudFormationTemplate#sub(String)}.
	 */
	public synchronized void target(String component, String aliasId, String ruleName) {
		Target target = new Target(component, aliasId, ruleName);
		if (!this.targets.contains(target)) {
			this.targets.add(target);
		}
	}

	/**
	 * Obtains the work on a schedule.
	 *
	 * @return Each {@link Schedule}.
	 */
	public synchronized List<Schedule> getSchedules() {
		return List.copyOf(this.schedules);
	}

	/**
	 * Adds the rules.
	 */
	private synchronized void write(CloudFormationTemplate template) {
		if (this.targets.isEmpty()) {
			return; // nothing hosted, such as a component described on its own
		}
		for (Schedule schedule : this.schedules) {
			Target target = this.targets.stream()
					.filter((each) -> Objects.equals(each.component, schedule.component)).findFirst()
					.orElseThrow(() -> new IllegalStateException("Nothing of "
							+ ((schedule.component == null) ? "the application" : "component " + schedule.component)
							+ " takes the schedule of " + schedule.path));
			String id = hash(target.aliasId + " " + schedule.path);
			String ruleId = "Schedule" + id;
			Map<String, Object> rule = new LinkedHashMap<>();
			rule.put("Name", CloudFormationTemplate.sub(target.ruleName + "-" + id));
			rule.put("Description", "Calls " + schedule.path);
			rule.put("ScheduleExpression", schedule.rate());
			rule.put("State", "ENABLED");
			rule.put("Targets", List.of(Map.of("Id", "function", "Arn", CloudFormationTemplate.ref(target.aliasId),
					"Input", "{\"" + EVENT_FIELD + "\":\"" + schedule.path + "\"}"))); // path is plain, so as it is
			template.addResource(ruleId, "AWS::Events::Rule", rule).notRunLocally();
			Map<String, Object> permission = new LinkedHashMap<>();
			permission.put("FunctionName", CloudFormationTemplate.ref(target.aliasId));
			permission.put("Action", "lambda:InvokeFunction");
			permission.put("Principal", "events.amazonaws.com");
			permission.put("SourceArn", CloudFormationTemplate.getAtt(ruleId, "Arn"));
			template.addResource("PermissionSchedule" + id, "AWS::Lambda::Permission", permission).notRunLocally();
		}
	}

	private static String hash(String value) {
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)), 0, 5);
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("No SHA-256", ex);
		}
	}

	/*
	 * ================= ModelPart =====================
	 */

	@Override
	public String getPartId() {
		return PART_ID;
	}

	@Override
	public synchronized Map<String, Object> save() {
		List<Object> schedules = new ArrayList<>();
		for (Schedule schedule : this.schedules) {
			schedules.add(Map.of("Path", schedule.path, "Minutes", schedule.interval.toMinutes()));
		}
		List<Object> targets = new ArrayList<>();
		for (Target target : this.targets) {
			targets.add(Map.of("AliasId", target.aliasId, "RuleName", target.ruleName));
		}
		return Map.of("Schedules", schedules, "Targets", targets);
	}

	/**
	 * Loads saved schedules, for the component being loaded.
	 *
	 * @param template Application's {@link CloudFormationTemplate}.
	 * @param data     Saved by {@link #save()}.
	 */
	@SuppressWarnings("unchecked")
	static void load(CloudFormationTemplate template, Map<String, Object> data) {
		for (Object item : (List<Object>) data.getOrDefault("Schedules", List.of())) {
			Map<String, Object> schedule = (Map<String, Object>) item;
			every(template, (String) schedule.get("Path"),
					Duration.ofMinutes(((Number) schedule.get("Minutes")).longValue()));
		}
		for (Object item : (List<Object>) data.getOrDefault("Targets", List.of())) {
			Map<String, Object> target = (Map<String, Object>) item;
			of(template).target(template.getComponent(), (String) target.get("AliasId"),
					(String) target.get("RuleName"));
		}
	}

}
