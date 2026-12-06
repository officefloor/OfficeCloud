# Storage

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

%{snippet|id=files|file=src/test/java/net/officefloor/cloud/storage/example/Application.java}

The whole of `Application.java` is then:

%{snippet|id=application|file=src/test/java/net/officefloor/cloud/storage/example/Application.java}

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

%{snippet|id=upload|file=src/test/java/net/officefloor/cloud/storage/example/CreateUpload.java}

and one to download from:

%{snippet|id=download|file=src/test/java/net/officefloor/cloud/storage/example/CreateDownload.java}

Their API paths, naming the application's own classes in place of these, `api/orders/{order}/receipt/upload.POST.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/orders/{order}/receipt/upload.POST.yml}

and `api/orders/{order}/receipt.GET.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/orders/{order}/receipt.GET.yml}

The page then uploads the file with `fetch(url, { method: "PUT", headers: { "Content-Type": file.type }, body: file })`, straight to the address. This is the one call made without `send`, as it goes to the bucket, not the application.

## Rules

* Check every key with `FileStore.checkKey`, and build it from what the application knows, never from a name the person typed.
* Keep each person's files under a key of their own, such as `receipts/<person>/`, and check with sign in that the person may reach a file before giving its address.
* Keep addresses short lived, minutes not hours. The longest allowed is one hour.
* Check the content type and size before giving an upload address, such as only PDFs up to 10 MB, so the bucket is not filled.
* Never make a file public.
