package net.officefloor.cloud.cloudformation;

import java.util.Collection;
import java.util.Map;

/**
 * Writes the maps, lists, text, numbers and booleans of a template as JSON.
 *
 * @author Daniel Sagenschneider
 */
class Json {

	static void write(Object value, StringBuilder json) {
		if (value == null) {
			json.append("null");
		} else if (value instanceof Map) {
			json.append('{');
			boolean isFirst = true;
			for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
				if (!isFirst) {
					json.append(',');
				}
				isFirst = false;
				text(String.valueOf(entry.getKey()), json);
				json.append(':');
				write(entry.getValue(), json);
			}
			json.append('}');
		} else if (value instanceof Collection) {
			json.append('[');
			boolean isFirst = true;
			for (Object item : (Collection<?>) value) {
				if (!isFirst) {
					json.append(',');
				}
				isFirst = false;
				write(item, json);
			}
			json.append(']');
		} else if ((value instanceof Number) || (value instanceof Boolean)) {
			json.append(value);
		} else {
			text(String.valueOf(value), json);
		}
	}

	private static void text(String value, StringBuilder json) {
		json.append('"');
		for (char character : value.toCharArray()) {
			switch (character) {
			case '"':
				json.append("\\\"");
				break;
			case '\\':
				json.append("\\\\");
				break;
			case '\n':
				json.append("\\n");
				break;
			case '\r':
				json.append("\\r");
				break;
			case '\t':
				json.append("\\t");
				break;
			default:
				if (character < 0x20) {
					json.append(String.format("\\u%04x", (int) character));
				} else {
					json.append(character);
				}
			}
		}
		json.append('"');
	}

	private Json() {
	}

}
