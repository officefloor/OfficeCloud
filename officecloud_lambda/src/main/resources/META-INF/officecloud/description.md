# Hosting

Runs the application's back end on AWS Lambda.
Requests reach it only through Amazon CloudFront, with AWS WAF always on, which also serves the front end from one address.
When run locally, the same back end runs as a plain web server.

Every application has it from the template, in `app/pom.xml`. Never add it again, and never remove it.

## The back end

`Application.java` is where each part the application uses is added:

%{snippet|id=application|file=src/test/java/net/officefloor/cloud/lambda/example/Application.java}

Each API path is a YAML file in `app/src/main/resources/officefloor/rest`, such as `api/greeting.GET.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/greeting.GET.yml}

answered by:

%{snippet|id=greeting|file=src/test/java/net/officefloor/cloud/lambda/example/GreetingApi.java}

How the pages are used is recorded by `POST /api/alive`, which OfficeCloud's Vite plugin sends, naming no one. Each event is a line in the function's log. Never remove `api/alive.POST.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/alive.POST.yml}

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

## Work on a schedule

Work the application does regularly, such as sending reminders each hour, is an endpoint answering `POST`, with its path under `/api/schedule/`, such as `api/schedule/reminders.POST.yml`. Name it, and how often, in the same `properties`:

```xml
<officecloud.lambda.schedules>/api/schedule/reminders every 1 hour</officecloud.lambda.schedules>
```

Several are separated by commas. In AWS a free EventBridge rule calls each. Run locally, a timer does, each minute at most, so its work is seen. A test calls the endpoint as any other. Never use a timer in the application, as Lambda stops it between requests.

* Only the schedule can call the path. Any request to `/api/schedule/` from outside is refused, so the endpoint needs no sign in, and no page may call it.
* It may be called twice for the same time, and is called again when it fails, so doing the work twice must do no harm.
* It must finish within the timeout. Do a limited amount each time, and leave the rest for the next.
* Times are from when it was deployed, so it can not be set to an hour of the day.

## Rules

* Keep every API path under `/api`. The front end answers every other path.
* A request and its response each carry at most 6 MB. Files larger go directly between the browser and storage.
* A request must finish within the timeout, 30 seconds by default. Never make the person wait on slow work.
* Keep nothing in memory between requests. Lambda may run several copies, and stops each when it pleases. Keep data in the key value store.
* Never write to files. Only `/tmp` can be written on Lambda, and it is lost.
* Never log a request's body, headers, cookies or tokens, or anything that names a person. The logs are kept for 30 days.
