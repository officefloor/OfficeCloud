package net.officefloor.cloud.dynamodb;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import net.officefloor.cloud.cloudformation.SeedType;
import net.officefloor.cloud.store.KeyValueStore;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * <p>
 * Loads the seed data of a {@link KeyValueStore}'s table, from
 * <code>store/&lt;table&gt;.json</code> of the application's seed folder.
 * <p>
 * The file holds each key with its fields, all text:
 *
 * <pre>
 * {
 *   "order-1": { "status": "paid", "total": "12.50" }
 * }
 * </pre>
 *
 * A table with no file starts empty. Seeded entries never expire.
 *
 * @author Daniel Sagenschneider
 */
public class StoreSeedType implements SeedType {

	/**
	 * Type of the seed.
	 */
	public static final String TYPE = "store";

	/**
	 * Folder of the seed folder holding each table's seed data.
	 */
	public static final String FOLDER = "store";

	/**
	 * Setting naming the table.
	 */
	public static final String TABLE_SETTING = "table";

	private static final ObjectMapper mapper = new ObjectMapper();

	/**
	 * Obtains the file holding a table's seed data.
	 *
	 * @param seed      The application's seed folder.
	 * @param tableName Name of the table.
	 * @return File, which may not exist.
	 */
	public static Path seedFile(Path seed, String tableName) {
		return seed.resolve(FOLDER).resolve(tableName + ".json");
	}

	/**
	 * Reads a table's seed data, checking its format.
	 *
	 * @param file File of the seed data.
	 * @return Fields by key, in the file's order.
	 * @throws IllegalArgumentException If not in the format.
	 * @throws Exception                If fails to read.
	 */
	public static Map<String, Map<String, String>> read(Path file) throws Exception {
		JsonNode root;
		try {
			root = mapper.readTree(Files.readString(file));
		} catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
			throw new IllegalArgumentException("Seed data " + file.getFileName() + " is not JSON: "
					+ ex.getOriginalMessage());
		}
		if ((root == null) || !root.isObject()) {
			throw new IllegalArgumentException(
					"Seed data " + file.getFileName() + " must be an object of each key with its fields");
		}
		Map<String, Map<String, String>> entries = new LinkedHashMap<>();
		for (Map.Entry<String, JsonNode> entry : root.properties()) {
			String key = entry.getKey();
			if (key.isEmpty()) {
				throw new IllegalArgumentException("Seed data " + file.getFileName() + " has an empty key");
			}
			if (!entry.getValue().isObject()) {
				throw new IllegalArgumentException(
						"Seed data " + file.getFileName() + " key " + key + " must be an object of its fields");
			}
			Map<String, String> fields = new LinkedHashMap<>();
			for (Map.Entry<String, JsonNode> field : entry.getValue().properties()) {
				if (!field.getValue().isTextual()) {
					throw new IllegalArgumentException("Seed data " + file.getFileName() + " key " + key + " field "
							+ field.getKey() + " must be text");
				}
				fields.put(field.getKey(), field.getValue().textValue());
			}
			entries.put(key, fields);
		}
		return entries;
	}

	/*
	 * ====================== SeedType ========================
	 */

	@Override
	public String getType() {
		return TYPE;
	}

	/**
	 * Saves every item that does not lapse by itself, by its key, as the seed
	 * data's format holds no expiry. A table with none writes nothing.
	 */
	@Override
	public void save(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception {
		String tableName = tableSetting(settings);
		Map<String, Map<String, String>> entries = new TreeMap<>();
		try (DynamoDbClient client = context.configure(DynamoDbClient.builder()).build()) {
			String physical = DynamoDbKeyValueStore.tableName(tableName, context);
			for (Map<String, AttributeValue> item : client.scanPaginator((request) -> request.tableName(physical))
					.items()) {
				if (item.containsKey(DynamoDbKeyValueStore.EXPIRES_AT_ATTRIBUTE)) {
					continue;
				}
				Map<String, String> fields = new TreeMap<>();
				AttributeValue values = item.get(DynamoDbKeyValueStore.VALUES_ATTRIBUTE);
				if ((values != null) && values.hasM()) {
					values.m().forEach((field, value) -> fields.put(field, value.s()));
				}
				entries.put(item.get(DynamoDbKeyValueStore.KEY_ATTRIBUTE).s(), fields);
			}
		}
		if (entries.isEmpty()) {
			return;
		}
		Path file = seedFile(saved, tableName);
		Files.createDirectories(file.getParent());
		Files.writeString(file, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(entries) + "\n");
	}

	/**
	 * Restores as seed data loads, into the table deployed.
	 */
	@Override
	public void restore(Map<String, Object> settings, Path saved, AfterDeploymentContext context) throws Exception {
		this.load(settings, saved, context);
	}

	private static String tableSetting(Map<String, Object> settings) {
		String tableName = (String) settings.get(TABLE_SETTING);
		if ((tableName == null) || tableName.isBlank()) {
			throw new IllegalArgumentException("Seed of a store needs its " + TABLE_SETTING);
		}
		return tableName;
	}

	@Override
	public void load(Map<String, Object> settings, Path seed, AfterDeploymentContext context) throws Exception {
		String tableName = (String) settings.get(TABLE_SETTING);
		if ((tableName == null) || tableName.isBlank()) {
			throw new IllegalArgumentException("Seed of a store needs its " + TABLE_SETTING);
		}
		Path file = seedFile(seed, tableName);
		if (!Files.isRegularFile(file)) {
			return; // starts empty
		}
		Map<String, Map<String, String>> entries = read(file);
		try (DynamoDbClient client = context.configure(DynamoDbClient.builder()).build()) {
			DynamoDbKeyValueStore store = new DynamoDbKeyValueStore(client,
					DynamoDbKeyValueStore.tableName(tableName, context),
					java.time.Clock.systemUTC());
			for (Map.Entry<String, Map<String, String>> entry : entries.entrySet()) {
				store.put(entry.getKey(), entry.getValue(), null);
			}
		}
	}

}
