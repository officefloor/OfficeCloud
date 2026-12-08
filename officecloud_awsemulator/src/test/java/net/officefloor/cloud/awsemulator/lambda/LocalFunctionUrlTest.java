package net.officefloor.cloud.awsemulator.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

}
