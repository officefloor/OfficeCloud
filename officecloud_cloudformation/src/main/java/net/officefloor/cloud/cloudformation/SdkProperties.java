package net.officefloor.cloud.cloudformation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import software.amazon.awssdk.core.SdkField;
import software.amazon.awssdk.core.SdkPojo;
import software.amazon.awssdk.core.util.SdkAutoConstructList;
import software.amazon.awssdk.core.util.SdkAutoConstructMap;

/**
 * <p>
 * Turns an AWS SDK request, such as a <code>CreateUserPoolRequest</code>, into
 * CloudFormation properties.
 * <p>
 * CloudFormation properties mostly share the API's member names, so one set of
 * settings, written once with the SDK, serves both the template and direct API
 * calls.
 *
 * @author Daniel Sagenschneider
 */
public class SdkProperties {

	/**
	 * Converts the request.
	 *
	 * @param request  Request, or any SDK object.
	 * @param renames  Member names that differ in CloudFormation, such as
	 *                 <code>PoolName</code> to <code>UserPoolName</code>.
	 * @param excluded Member names to leave out.
	 * @return CloudFormation properties.
	 */
	public static Map<String, Object> of(SdkPojo request, Map<String, String> renames, Set<String> excluded) {
		Map<String, Object> properties = new LinkedHashMap<>();
		for (SdkField<?> field : request.sdkFields()) {
			String name = field.memberName();
			if (excluded.contains(name)) {
				continue;
			}
			Object raw = field.getValueOrDefault(request);
			if ((raw == null) || (raw instanceof SdkAutoConstructList) || (raw instanceof SdkAutoConstructMap)) {
				continue; // not set
			}
			properties.put(renames.getOrDefault(name, name), convert(raw));
		}
		return properties;
	}

	private static Object convert(Object value) {
		if (value == null) {
			return null;
		} else if (value instanceof SdkPojo) {
			return of((SdkPojo) value, Map.of(), Set.of());
		} else if (value instanceof List) {
			List<Object> list = new ArrayList<>();
			for (Object item : (List<?>) value) {
				list.add(convert(item));
			}
			return list;
		} else if (value instanceof Map) {
			Map<String, Object> map = new LinkedHashMap<>();
			for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
				map.put(String.valueOf(entry.getKey()), convert(entry.getValue()));
			}
			return map;
		}
		return value;
	}

	private SdkProperties() {
	}

}
