package net.officefloor.cloud.storage.example;

// START SNIPPET: download
import java.time.Duration;

import net.officefloor.cloud.storage.FileStore;
import net.officefloor.web.HttpPathParameter;
import net.officefloor.web.ObjectResponse;

/**
 * Gives the browser an address to download a receipt from directly.
 */
public class CreateDownload {

	public static class Download {
		public String url;
	}

	public void create(@HttpPathParameter("order") String order, FileStore files,
			ObjectResponse<Download> response) {
		String key = FileStore.checkKey("receipts/" + order + ".pdf");
		Download download = new Download();
		download.url = files.downloadUrl(key, Duration.ofMinutes(10), "receipt-" + order + ".pdf").toString();
		response.send(download);
	}
}
// END SNIPPET: download
