package net.officefloor.cloud.storage.example;

// START SNIPPET: upload
import java.time.Duration;

import net.officefloor.cloud.storage.FileStore;
import net.officefloor.web.HttpObject;
import net.officefloor.web.HttpPathParameter;
import net.officefloor.web.ObjectResponse;

/**
 * Gives the browser an address to upload a receipt to directly.
 */
public class CreateUpload {

	@HttpObject
	public static class UploadRequest {
		public String contentType;
		public long size;
	}

	public static class Upload {
		public String key;
		public String url;
	}

	public void create(@HttpPathParameter("order") String order, UploadRequest request, FileStore files,
			ObjectResponse<Upload> response) {
		Upload upload = new Upload();
		upload.key = FileStore.checkKey("receipts/" + order + ".pdf");
		upload.url = files.uploadUrl(upload.key, request.contentType, request.size, Duration.ofMinutes(10))
				.toString();
		response.send(upload);
	}
}
// END SNIPPET: upload
