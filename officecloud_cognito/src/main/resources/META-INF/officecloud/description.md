# Signing in

The base of signing people in to the application with Amazon Cognito.
Signing in starts a session held on the server. The browser keeps only the session's id, in a cookie its scripts can not read, so tokens never reach the page.
Cognito groups are the roles, such as `admin`.

It offers no way of signing in by itself. Each way, such as a user name and password or signing in with a provider, is a component of its own, listed with the others. Add this, then at least one of them, and follow each one's guide for its endpoints. Being added is all each needs on the back end.

Use it for every sign in. Never write a sign in, a password check or a session of the application's own.

## Adding it

Add the dependency to `app/pom.xml`, without a version, as the platform names it:

```xml
<dependency>
	<groupId>net.officefloor.cloud</groupId>
	<artifactId>officecloud_cognito</artifactId>
</dependency>
```

Then add sign in to `extend` in `Application.java`:

%{snippet|id=signin|file=src/test/java/net/officefloor/cloud/cognito/example/Application.java}

The whole of `Application.java` is then:

%{snippet|id=application|file=src/test/java/net/officefloor/cloud/cognito/example/Application.java}

Each setting of the description's `configuration` is kept in `app/src/main/resources/officecloud/cognito.properties`, one `name=value` on each line, never in Java. Each way of signing in keeps its own in a file of its own, as its guide says, and adding one with `add_component` sets what it can itself.
The secrets sign in needs are kept by OfficeCloud. Never put one in code or a file.

## The sign in endpoints

Every way of signing in shares these, under `/api/auth`. Call each with `send` in `web/src/api.ts`, as every call with a body is.

| Call | Does |
| --- | --- |
| `GET /api/auth/me` | The person signed in, `{"subject", "username", "groups"}`, or `401` when no one is. The front end knows it is signed in when this answers `200` |
| `POST /api/auth/logout` | Signs out |

Each way of signing in adds its own, as its guide says.

## Only for people signed in

Annotate a step's method with `@HttpAccess`, from `net.officefloor.web.security`, so only a person signed in runs it. Anyone else is answered `401`.
Take `CognitoClaims` to know who is signed in. Keep each person's data against `getSubject()`, as it never changes for that person.

%{snippet|id=step|file=src/test/java/net/officefloor/cloud/cognito/example/LoadMyOrders.java}

It is the first step of its API path, `api/my/orders.GET.yml`, naming the application's own classes in place of these:

%{snippet|file=src/test/example/officefloor/rest/api/my/orders.GET.yml}

Give a role to let only some people in. Anyone signed in without the role is answered `403`.

%{snippet|id=admin|file=src/test/java/net/officefloor/cloud/cognito/example/ApproveOrder.java}

## Trying it locally

When the application runs locally, on AWS Emulator, it starts with the users in `seed/users/officecloud.json`, so the person can sign in as each to try it. Each user name has its password, of at least 12 characters, and its groups, each being a role the application has, such as `admin`:

%{snippet|file=src/test/seed/users/officecloud.json}

Seed data is only ever loaded into the emulator, never deployed to AWS. So these passwords are only for trying the application, and never a real person's. Tell the person the user names and passwords to try it with.

## Rules

* Use these endpoints, and those of each way of signing in added, for every sign in. Never add another way in.
* Check each step that reads or changes a person's data with `@HttpAccess`, and only read or change that person's own data, unless their role allows more.
* Never log, show or keep a password, code, token or session cookie.
* The application's first administrator is asked for when it is first deployed.
