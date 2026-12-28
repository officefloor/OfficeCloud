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
| `GET /api/auth/me` | The person signed in, `{"subject", "username", "groups"}`, with their `email`, `emailVerified`, `name`, `givenName`, `familyName` and `phone`, each left out when not known, or `401` when no one is. The front end knows it is signed in when this answers `200` |
| `POST /api/auth/logout` | Signs out |
| `DELETE /api/auth/users/{username}` | An administrator removes a person's account. Answers `204`, `403` without the role, `404` when there is no such account, or `409` for their own |

Each way of signing in adds its own, as its guide says.

## The person's email, name and phone

`CognitoClaims` gives what is known of the person signed in, as does `GET /api/auth/me`: `getEmail()`, `getName()`, `getGivenName()`, `getFamilyName()` and `getPhone()`. Use them rather than asking the person again, such as to greet them by name, fill in a form or write to them.

%{snippet|id=person|file=src/test/java/net/officefloor/cloud/cognito/example/PrepareMyContact.java}

* Each may be `null`, as each way of signing in gives different ones, and a person may keep some back. Ask for what is missing on a page of the application, only when it is needed, and let the person correct what is given.
* No provider gives a phone number. Ask for it when needed, such as for a delivery.
* An email is where to write to the person, not proof of who they are, unless `isEmailVerified()`. Keep a person's data against `getSubject()`, and never find an account, link two or decide access by an email.
* They are only there while the person is signed in. Keep the ones the application needs at other times, such as the email of an order, with its own data. Keep no more than it needs, and say in the privacy policy what is kept.
* Never log them.

## Only for people signed in

Annotate a step's method with `@HttpAccess`, from `net.officefloor.web.security`, so only a person signed in runs it. Anyone else is answered `401`.
Take `CognitoClaims` to know who is signed in. Keep each person's data against `getSubject()`, as it never changes for that person.

%{snippet|id=step|file=src/test/java/net/officefloor/cloud/cognito/example/LoadMyOrders.java}

It is the first step of its API path, `api/my/orders.GET.yml`, naming the application's own classes in place of these:

%{snippet|file=src/test/example/officefloor/rest/api/my/orders.GET.yml}

Give a role to let only some people in. Anyone signed in without the role is answered `403`.

%{snippet|id=admin|file=src/test/java/net/officefloor/cloud/cognito/example/ApproveOrder.java}

## Deleting a person

An application where an administrator deletes a person must also remove their account. Otherwise they can still sign in, and their email can not be used to sign up again. Removing it also ends their sign ins on every device, at once.

Where the application keeps anything of the person, such as their name or bookings, do both in the one step, so neither is left behind:

%{snippet|id=remove|file=src/test/java/net/officefloor/cloud/cognito/example/RemoveMember.java}

Where it keeps nothing of them, call `DELETE /api/auth/users/{username}` from the page.

* The user name is the one `CognitoClaims` gives as `getUsername()`, also for a person who signs in through a provider. Keep it with the application's data of the person, so the page listing people has it.
* Never call Cognito for this yourself.
* An administrator can not remove themselves, so there is always one. Leave the button out beside their own name.
* Ask before deleting, saying they will no longer be able to sign in and it can not be undone.
* A person who may sign themselves up, or signs in through a provider, may do so again, as a new person with none of what was kept. Tell the person building the application so.

## Trying it locally

When the application runs locally, on AWS Emulator, it starts with the users in `seed/users/officecloud.json`, so the person can sign in as each to try it. Each user name has its password, of at least 12 characters, and its groups, each being a role the application has, such as `admin`:

%{snippet|file=src/test/seed/users/officecloud.json}

Each may also have an `email`, a `name`, being the full name, and a `phone`, being `+`, the country code and the number with only digits. Give those the application uses, made up, with every email at `example.com`. Signing in through a provider's stand in makes up those the provider gives that are missing.

Seed data is only ever loaded into the emulator, never deployed to AWS. So these passwords are only for trying the application, and never a real person's. Tell the person the user names and passwords to try it with.

## Rules

* Use these endpoints, and those of each way of signing in added, for every sign in. Never add another way in.
* Check each step that reads or changes a person's data with `@HttpAccess`, and only read or change that person's own data, unless their role allows more.
* Never log, show or keep a password, code, token or session cookie.
* The application's first administrator is asked for when it is first deployed.
