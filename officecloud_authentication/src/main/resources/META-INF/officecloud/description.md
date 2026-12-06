# Authentication

Signs people in to the application with Amazon Cognito.
Signing in starts a session held on the server. The browser keeps only the session's id, in a cookie its scripts can not read, so tokens never reach the page.
Cognito groups are the roles, such as `admin`.

Use it for every sign in. Never write a sign in, a password check or a session of the application's own.

## Adding it

Add the dependency to `app/pom.xml`, without a version, as the platform names it:

```xml
<dependency>
	<groupId>net.officefloor.cloud</groupId>
	<artifactId>officecloud_authentication</artifactId>
</dependency>
```

Then add sign in to `extend` in `Application.java`:

%{snippet|id=signin|file=src/test/java/net/officefloor/cloud/authentication/example/Application.java}

The whole of `Application.java` is then:

%{snippet|id=application|file=src/test/java/net/officefloor/cloud/authentication/example/Application.java}

Each setting of the description's `configuration` is given with `signIn.addProperty`, as `mfa.issuer` is above.
The secrets sign in needs are kept by OfficeCloud. Never put one in code or a file.

## The sign in endpoints

The front end signs in through these, under `/api/auth`. Each body is JSON. Call each with `send` in `web/src/api.ts`, as every call with a body is.

| Call | Does |
| --- | --- |
| `POST /api/auth/login` | Signs in with `{"username", "password"}`. Answers `200` with the person, `401` if refused, or `202` with `{"challenge": "MFA"}` or `{"challenge": "NEW_PASSWORD"}` when a further step is needed |
| `POST /api/auth/login/mfa` | Finishes signing in with `{"code"}` from the person's authenticator app |
| `POST /api/auth/login/password` | Sets a password on first signing in after an invitation |
| `GET /api/auth/me` | The person signed in, `{"subject", "username", "groups"}`, or `401` when no one is. The front end knows it is signed in when this answers `200` |
| `POST /api/auth/logout` | Signs out |
| `POST /api/auth/password/forgot`, `/password/reset` and `/password/change` | Resets a forgotten password through an emailed code, or changes it |
| `POST /api/auth/users` | An administrator invites a person with `{"username", "email"}`. Cognito emails them a temporary password |
| `POST /api/auth/signup`, `/signup/confirm` and `/signup/resend` | When `sign.up` is `true`, a person signs themselves up, after solving `GET /api/auth/captcha` |
| `GET /api/auth/mfa`, `POST /api/auth/mfa/setup`, `/mfa/confirm` and `/mfa/disable` | The signed in person manages their authenticator app |

Sign in, sending email and checking codes are each limited for each address by AWS WAF, so guessing passwords is slowed.

## Only for people signed in

Annotate a step's method with `@HttpAccess`, from `net.officefloor.web.security`, so only a person signed in runs it. Anyone else is answered `401`.
Take `CognitoClaims` to know who is signed in. Keep each person's data against `getSubject()`, as it never changes for that person.

%{snippet|id=step|file=src/test/java/net/officefloor/cloud/authentication/example/LoadMyOrders.java}

It is the first step of its API path, `api/my/orders.GET.yml`, naming the application's own classes in place of these:

%{snippet|file=src/test/example/officefloor/rest/api/my/orders.GET.yml}

Give a role to let only some people in. Anyone signed in without the role is answered `403`.

%{snippet|id=admin|file=src/test/java/net/officefloor/cloud/authentication/example/ApproveOrder.java}

## Trying it locally

When the application runs locally, on AWS Emulator, it starts with the users in `seed/users/officecloud.json`, so the person can sign in as each to try it. Each user name has its password, of at least 12 characters, and its groups, each being a role the application has, such as `admin`:

%{snippet|file=src/test/seed/users/officecloud.json}

Seed data is only ever loaded into the emulator, never deployed to AWS. So these passwords are only for trying the application, and never a real person's. Tell the person the user names and passwords to try it with.

## Rules

* Use these endpoints for every sign in. Never add another way in.
* Check each step that reads or changes a person's data with `@HttpAccess`, and only read or change that person's own data, unless their role allows more.
* Never log, show or keep a password, code, token or session cookie.
* The application's first administrator is asked for when it is first deployed. Others are invited with `POST /api/auth/users`, unless `sign.up` lets people sign themselves up.
