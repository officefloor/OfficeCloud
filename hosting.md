# Hosting

> **When to use it.** Always. It is already in every application, so never add it again. Read its guide to change how the back end runs, such as its memory or how long a request may take.
>
> This is the guide an AI reads of `hosting` through OfficeBuild's MCP server, so it speaks to the AI. The person is whoever the application is for.

Runs the application's back end on AWS Lambda.
Requests reach it only through Amazon CloudFront, with AWS WAF always on, which also serves the front end from one address.
When run locally, the same back end runs as a plain web server.

Every application has it from the template, in `app/pom.xml`. Never add it again, and never remove it.

## The back end

`Application.java` is where each part the application uses is added:

```java
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, run on AWS Lambda behind CloudFront.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		// Each part from OfficeCloud is added here, when the application needs it
	}

}
```

Each API path is a YAML file in `app/src/main/resources/officefloor/rest`, such as `api/greeting.GET.yml`:

```yaml
service:
  class: net.officefloor.cloud.lambda.example.GreetingApi
```

answered by:

```java
import net.officefloor.web.ObjectResponse;

/**
 * Answers <code>GET /api/greeting</code>.
 */
public class GreetingApi {

	public static class Greeting {
		public String message;

		public Greeting(String message) {
			this.message = message;
		}
	}

	public void greeting(ObjectResponse<Greeting> response) {
		response.send(new Greeting("Hello"));
	}
}
```

How the pages are used is recorded by `POST /api/alive`, which OfficeCloud's Vite plugin sends, naming no one. Each event is a line in the function's log. Never remove `api/alive.POST.yml`:

```yaml
# POST /api/alive, recording how the pages are used, sent by the front end,
# naming no one. OfficeCloud's Vite plugin sends it. Never remove it.
service:
  class: net.officefloor.cloud.lambda.UsageEndpoint
  method: record
```

## Changing how it runs

Each setting of the description's `configuration` goes in the `properties` of OfficeBuild's plugin in `app/pom.xml`, such as giving each request longer:

```xml
<plugin>
	<groupId>net.officefloor.build</groupId>
	<artifactId>officebuild-maven-plugin</artifactId>
	<configuration>
		<properties>
			<officecloud.lambda.timeout>20</officecloud.lambda.timeout>
		</properties>
	</configuration>
</plugin>
```

The defaults stay inside Lambda's free allowance for a small business. Change one only when the person agrees.

## Rules

* Keep every API path under `/api`. The front end answers every other path.
* A request and its response each carry at most 6 MB. Files larger go directly between the browser and storage.
* A request must finish within the timeout, 30 seconds by default. Never make the person wait on slow work.
* Keep nothing in memory between requests. Lambda may run several copies, and stops each when it pleases. Keep data in the key value store.
* Never write to files. Only `/tmp` can be written on Lambda, and it is lost.
* Never log a request's body, headers, cookies or tokens, or anything that names a person. The logs are kept for 30 days.

## Configuration

| Property | Is |
| --- | --- |
| `officecloud.lambda.memory` | Memory of the function, in MB. 512 by default. More runs faster but uses the free allowance sooner. |
| `officecloud.lambda.timeout` | Longest a request may take, in seconds. 30 by default, which is as long as CloudFront waits. |
| `officecloud.lambda.architecture` | arm64, the default, or x86_64. arm64 costs less once beyond the free allowance. |
| `officecloud.lambda.log.retention.days` | Days the logs are kept, including how the pages are used. 30 by default. |
| `officecloud.lambda.concurrency` | Most requests run at once. No limit of its own by default. A new AWS account may have too little to set this. |
| `officecloud.lambda.name` | Name of the back end's resources. Defaults to the back end's name. Never set it, as it names what is deployed. |
| `officecloud.lambda.paths` | Paths the back end answers behind the front end, separated by commas. /auth/*,/api/* by default, so keep every API path under /api. |
