package net.officefloor.cloud.awsemulator.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link LocalFunctionUrl}.
 *
 * @author Daniel Sagenschneider
 */
public class LocalFunctionUrlTest {

	@TempDir
	Path frontEnd;

	/**
	 * A browser opens spare secured connections it may never send on. Each holds
	 * a thread until its first request, so the page's next file must still be
	 * served, however many are open.
	 */
	@Test
	public void servesWhileSpareConnectionsAreOpen() throws Exception {
		Files.writeString(this.frontEnd.resolve("index.html"), "<p>Hello</p>");
		Files.writeString(this.frontEnd.resolve("style.css"), "p { color: blue; }");
		try (LocalFunctionUrl url = new LocalFunctionUrl(
				new LocalFunctionUrl.Configuration((event) -> "{\"statusCode\":200}").frontEnd(this.frontEnd, "/api/"))) {
			SSLContext trusting = SSLContext.getInstance("TLS");
			trusting.init(null, url.getTrustManagers(), null);
			List<SSLSocket> spare = new ArrayList<>();
			try {
				for (int i = 0; i < 8; i++) {
					SSLSocket socket = (SSLSocket) trusting.getSocketFactory().createSocket("localhost",
							url.getUrl().getPort());
					// Waits only so long, so a server out of threads fails rather than hangs
					socket.setSoTimeout(5000);
					socket.startHandshake();
					spare.add(socket);
				}
				HttpClient client = HttpClient.newBuilder().sslContext(trusting).connectTimeout(Duration.ofSeconds(5))
						.build();
				HttpResponse<String> response = client.send(HttpRequest.newBuilder(url.getUrl().resolve("/style.css"))
						.timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(200, response.statusCode());
				assertEquals("p { color: blue; }", response.body());
			} finally {
				for (SSLSocket socket : spare) {
					socket.close();
				}
			}
		}
	}

	/**
	 * As through CloudFront on AWS, a DELETE with a body is refused before the
	 * function, even with the hash of its body, and one without is answered.
	 */
	@Test
	public void refusesDeleteWithBody() throws Exception {
		List<String> invoked = new ArrayList<>();
		try (LocalFunctionUrl url = new LocalFunctionUrl(new LocalFunctionUrl.Configuration((event) -> {
			invoked.add(event);
			return "{\"statusCode\":204}";
		}))) {
			SSLContext trusting = SSLContext.getInstance("TLS");
			trusting.init(null, url.getTrustManagers(), null);
			HttpClient client = HttpClient.newBuilder().sslContext(trusting).connectTimeout(Duration.ofSeconds(5))
					.build();
			byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
			HttpRequest.Builder request = HttpRequest.newBuilder(url.getUrl().resolve("/api/notes/1"))
					.timeout(Duration.ofSeconds(5));
			assertEquals(403, client.send(request.copy().header("x-amz-content-sha256", LocalFunctionUrl.sha256(body))
					.method("DELETE", HttpRequest.BodyPublishers.ofByteArray(body)).build(),
					HttpResponse.BodyHandlers.discarding()).statusCode());
			assertEquals(List.of(), invoked, "Never reaches the function");
			assertEquals(204, client.send(request.copy().DELETE().build(), HttpResponse.BodyHandlers.discarding())
					.statusCode());
			assertEquals(1, invoked.size());
		}
	}

	/**
	 * A timer calls work on a schedule, in place of AWS's rule, and carries on
	 * after a failure.
	 */
	@Test
	public void callsSchedule() throws Exception {
		java.util.concurrent.BlockingQueue<String> invoked = new java.util.concurrent.LinkedBlockingQueue<>();
		LocalFunctionUrl url = new LocalFunctionUrl(new LocalFunctionUrl.Configuration((event) -> {
			invoked.add(event);
			return (invoked.size() == 1) ? "{\"errorType\":\"IOException\",\"errorMessage\":\"Failed\"}"
					: "{\"statusCode\":204}";
		}).schedule("/api/schedule/check", Duration.ofMillis(50)));
		try {
			for (int i = 0; i < 3; i++) {
				assertEquals("{\"officecloudSchedule\":\"/api/schedule/check\"}",
						invoked.poll(5, java.util.concurrent.TimeUnit.SECONDS));
			}
		} finally {
			url.close();
		}
	}

	@Test
	public void callsScheduleNow() throws Exception {
		List<String> invoked = new ArrayList<>();
		try (LocalFunctionUrl url = new LocalFunctionUrl(new LocalFunctionUrl.Configuration((event) -> {
			invoked.add(event);
			return (invoked.size() == 1) ? "{\"statusCode\":204}" : "{\"errorMessage\":\"Answered 500\"}";
		}).schedule("/api/schedule/check", Duration.ofHours(1)))) {
			url.callSchedule("/api/schedule/check");
			assertEquals(List.of("{\"officecloudSchedule\":\"/api/schedule/check\"}"), invoked);
			assertEquals("Answered 500", org.junit.jupiter.api.Assertions
					.assertThrows(java.io.IOException.class, () -> url.callSchedule("/api/schedule/check"))
					.getMessage());
		}
	}

}
