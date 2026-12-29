# Storage

> **When to use it.** The application keeps files people upload or download, such as receipts, photos or documents, and the person agrees to storage costing a little money for each gigabyte kept. Keep data that is not a file in the key value store.
>
> This is the guide an AI reads of `storage` through OfficeBuild's MCP server, so it speaks to the AI. The person is whoever the application is for.

Keeps files in a private Amazon S3 bucket, each found by its key, such as `receipts/order-1.pdf`.
No one reaches the bucket except through the application.

It is optional. S3 has no lasting free allowance, so each gigabyte kept costs a little money each month. Add it only when the application keeps files, and the person agrees.

Steps use `FileStore`, from `net.officefloor.cloud.storage`, never S3 itself.

## Adding it

Add the dependency to `app/pom.xml`, without a version, as the platform names it:

```xml
<dependency>
	<groupId>net.officefloor.cloud</groupId>
	<artifactId>officecloud_storage</artifactId>
</dependency>
```

Then add the store of files to `extend` in `Application.java`:

```java
OfficeArchitect office = context.getOfficeArchitect();

// Keeps files, in a private bucket
office.addOfficeManagedObjectSource("FILES", FileStoreManagedObjectSource.class.getName())
		.addOfficeManagedObject("FILES", ManagedObjectScope.THREAD);
```

The whole of `Application.java` is then:

```java
import net.officefloor.cloud.s3.FileStoreManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, keeping files.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		OfficeArchitect office = context.getOfficeArchitect();

		// Keeps files, in a private bucket
		office.addOfficeManagedObjectSource("FILES", FileStoreManagedObjectSource.class.getName())
				.addOfficeManagedObject("FILES", ManagedObjectScope.THREAD);
	}

}
```

## Using it

A step takes `FileStore` as a parameter.

| Method | Does |
| --- | --- |
| `uploadUrl(key, contentType, size, validFor)` | An address the browser uploads one file to directly, with a `PUT` of exactly that content type and size |
| `downloadUrl(key, validFor, downloadName)` | An address the browser downloads the file from directly. `downloadName` saves it under that name, or `null` shows it in the browser |
| `put(key, content, contentType)` | Keeps a small file the application made itself |
| `get(key)` | Reads a file, as a `StoredFile` to close, or empty if there is none |
| `list(prefix)` | The keys starting with a prefix, such as `receipts/` |
| `delete(key)` | Removes a file |

Files people upload or download go directly between the browser and the bucket, as a request through the application carries at most 6 MB.
So a step gives the browser an address to upload to:

```java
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
```

and one to download from:

```java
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
```

Their API paths, naming the application's own classes in place of these, `api/orders/{order}/receipt/upload.POST.yml`:

```yaml
create:
  class: net.officefloor.cloud.storage.example.CreateUpload
```

and `api/orders/{order}/receipt.GET.yml`:

```yaml
create:
  class: net.officefloor.cloud.storage.example.CreateDownload
```

The page then uploads the file with `fetch(url, { method: "PUT", headers: { "Content-Type": file.type }, body: file })`, straight to the address. This is the one call made without `send`, as it goes to the bucket, not the application.

## Rules

* Check every key with `FileStore.checkKey`, and build it from what the application knows, never from a name the person typed.
* Keep each person's files under a key of their own, such as `receipts/<person>/`, and check with sign in that the person may reach a file before giving its address.
* Keep addresses short lived, minutes not hours. The longest allowed is one hour.
* Check the content type and size before giving an upload address, such as only PDFs up to 10 MB, so the bucket is not filled.
* Never make a file public.

## Configuration

| Property | Is |
| --- | --- |
| `bucket` | The name of the bucket within the application. files by default. Rarely needed, as one bucket keeps every file under keys of their own. |
| `origins` | Further https addresses whose pages may upload and download directly, separated by commas. The application's own address is always allowed. Rarely needed. |
