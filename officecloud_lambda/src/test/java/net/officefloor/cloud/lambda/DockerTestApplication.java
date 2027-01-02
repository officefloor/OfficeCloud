package net.officefloor.cloud.lambda;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource;
import net.officefloor.cloud.s3.FileStoreManagedObjectSource;
import net.officefloor.cloud.storage.FileStore;
import net.officefloor.cloud.storage.StoredFile;
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.compile.impl.ApplicationOfficeFloorSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.compile.spi.office.extension.OfficeExtensionContext;
import net.officefloor.compile.spi.office.extension.OfficeExtensionService;
import net.officefloor.compile.spi.office.extension.OfficeExtensionServiceFactory;
import net.officefloor.compile.spi.officefloor.DeployedOffice;
import net.officefloor.compile.spi.officefloor.OfficeFloorDeployer;
import net.officefloor.compile.spi.officefloor.extension.OfficeFloorExtensionContext;
import net.officefloor.compile.spi.officefloor.extension.OfficeFloorExtensionService;
import net.officefloor.compile.spi.officefloor.extension.OfficeFloorExtensionServiceFactory;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.plugin.section.clazz.ClassSectionSource;
import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.HttpRequest;
import net.officefloor.server.http.HttpResponse;
import net.officefloor.server.http.HttpServer;
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Application for {@link OfficeCloudLambdaDockerTest}, keeping items in a
 * {@link KeyValueStore}.
 * <p>
 * It is found on the class path, so it is only active when the test describes
 * it in the JVM, or in the Lambda container, where the test sets
 * {@link #ENVIRONMENT_VARIABLE}.
 *
 * @author Daniel Sagenschneider
 */
public class DockerTestApplication implements OfficeExtensionServiceFactory, OfficeExtensionService {

	/**
	 * Environment variable making the application active.
	 */
	public static final String ENVIRONMENT_VARIABLE = "OFFICECLOUD_LAMBDA_DOCKER_TEST";

	/**
	 * Setting the application reads, to show settings arrive.
	 */
	public static final String GREETING_SETTING = "officecloud.test.greeting";

	/**
	 * Table of the items.
	 */
	public static final String TABLE = "lambda_items";

	/**
	 * Whether the test is describing the application in the JVM.
	 */
	static volatile boolean describing = false;

	private static boolean isActive() {
		return describing || "true".equals(System.getenv(ENVIRONMENT_VARIABLE));
	}

	/**
	 * Services the requests.
	 */
	public static class Items {
		public void service(ServerHttpConnection connection, KeyValueStore store, FileStore files)
				throws IOException {
			HttpRequest request = connection.getRequest();
			HttpResponse response = connection.getResponse();
			String path = request.getUri();
			int query = path.indexOf('?');
			if (query >= 0) {
				path = path.substring(0, query);
			}

			// Settings reach the function
			if (path.equals("/api/greeting")) {
				response.getEntityWriter().write(AwsDeployment.environmentSetting(GREETING_SETTING));
				return;
			}

			// Work on a schedule, failing when there is no greeting to keep
			if (path.equals("/api/schedule/greeting")) {
				files.put("files/scheduled", AwsDeployment.environmentSetting(GREETING_SETTING)
						.getBytes(java.nio.charset.StandardCharsets.UTF_8), "text/plain");
				response.setStatus(HttpStatus.NO_CONTENT);
				return;
			}
			if (path.equals("/api/schedule/fails")) {
				throw new IOException("Nothing to do");
			}

			// Webhook, answering what it was sent
			if (path.equals("/api/webhooks/echo")) {
				response.getEntity().write(request.getEntity().readAllBytes());
				return;
			}

			// Files kept in S3, in AWS Emulator, with the bucket from a stack setting
			if (path.startsWith("/api/files/")) {
				String fileKey = "files/" + path.substring("/api/files/".length());
				if (request.getMethod().getEnum() == HttpMethod.HttpMethodEnum.PUT) {
					files.put(fileKey, request.getEntity().readAllBytes(), "text/plain");
					response.setStatus(HttpStatus.NO_CONTENT);
					return;
				}
				if (request.getUri().endsWith("?download")) {
					response.getEntityWriter()
							.write(files.downloadUrl(fileKey, java.time.Duration.ofMinutes(5), null).toString());
					return;
				}
				Optional<StoredFile> file = files.get(fileKey);
				if (file.isEmpty()) {
					response.setStatus(HttpStatus.NOT_FOUND);
					return;
				}
				try (StoredFile stored = file.get()) {
					response.setContentType(stored.getContentType(), null);
					response.getEntity().write(stored.getContent().readAllBytes());
				}
				return;
			}

			// Items kept in DynamoDB, in AWS Emulator
			if (!path.startsWith("/api/items/")) {
				response.setStatus(HttpStatus.NOT_FOUND);
				return;
			}
			String key = "item." + path.substring("/api/items/".length());
			if (request.getMethod().getEnum() == HttpMethod.HttpMethodEnum.PUT) {
				String value = new String(request.getEntity().readAllBytes(), StandardCharsets.UTF_8);
				store.put(key, Map.of("value", value), null);
				response.getCookies().setCookie("__Host-officecloud_test", "saved",
						(cookie) -> cookie.setSecure(true).setHttpOnly(true).setPath("/"));
				response.setStatus(HttpStatus.NO_CONTENT);
				return;
			}
			Optional<Map<String, String>> item = store.get(key);
			if (item.isEmpty()) {
				response.setStatus(HttpStatus.NOT_FOUND);
				return;
			}
			response.setContentType("text/plain", null);
			response.getEntityWriter().write(item.get().get("value"));
		}
	}

	/*
	 * ================= OfficeExtensionService ===================
	 */

	@Override
	public OfficeExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extendOffice(OfficeArchitect officeArchitect, OfficeExtensionContext context) throws Exception {
		if (!isActive()) {
			return;
		}
		officeArchitect.enableAutoWireObjects();
		OfficeManagedObjectSource store = officeArchitect.addOfficeManagedObjectSource("STORE",
				KeyValueStoreManagedObjectSource.class.getName());
		store.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_TABLE, TABLE);
		store.addOfficeManagedObject("STORE", ManagedObjectScope.THREAD);
		OfficeManagedObjectSource files = officeArchitect.addOfficeManagedObjectSource("FILES",
				FileStoreManagedObjectSource.class.getName());
		files.addOfficeManagedObject("FILES", ManagedObjectScope.THREAD);
		officeArchitect.addOfficeSection("SERVICE", ClassSectionSource.class.getName(), Items.class.getName());
	}

	/**
	 * Serves the application over HTTP.
	 */
	public static class Server implements OfficeFloorExtensionServiceFactory, OfficeFloorExtensionService {

		@Override
		public OfficeFloorExtensionService createService(ServiceContext context) throws Throwable {
			return this;
		}

		@Override
		public void extendOfficeFloor(OfficeFloorDeployer officeFloorDeployer, OfficeFloorExtensionContext context)
				throws Exception {
			if (!isActive()) {
				return;
			}
			DeployedOffice office = officeFloorDeployer.getDeployedOffice(ApplicationOfficeFloorSource.OFFICE_NAME);
			new HttpServer(office.getDeployedOfficeInput("SERVICE", "service"), officeFloorDeployer, context);
		}
	}

}
