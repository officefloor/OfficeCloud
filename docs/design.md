# OfficeCloud design

Status: draft, 27 November 2026.

## Purpose

OfficeCloud is an OfficeFloor feature.
It gives OfficeFloor applications ready to use cloud services: configuration, secrets, database, sign in, file storage and email.
It makes OfficeFloor easier to adopt, because these are what most applications need first.

OfficeCloud is general purpose.
Any OfficeFloor developer can use it on its own.
OfficeAssistant will later generate applications on it, but OfficeCloud does not depend on OfficeAssistant.

The tools that build, deploy and run applications locally are in [OfficeBuild](https://github.com/officefloor/OfficeBuild), which depends on OfficeCloud. OfficeCloud keeps what a component needs: the CloudFormation model each describes itself in, `describe`, and AWS Emulator for its tests, so its tests never need OfficeBuild.

| | |
| --- | --- |
| Licence | Apache 2.0 |
| Repository | github.com/officefloor/OfficeCloud |
| Website | [cloud.officefloor.net](https://cloud.officefloor.net), with documentation and tutorials, in the same way as [officefloor.net](https://officefloor.net) |
| Depends on | A released OfficeFloor version. Currently 4.0.x |
| Java | 17 or later, matching OfficeFloor |
| First cloud | AWS. Azure possibly later |

## Related documents

| Document | What it holds |
| --- | --- |
| [Decisions](decisions.md) | Every decision, and the open questions |
| [Milestone 1: emulator spike](milestone-1-emulator-spike.md) | The next piece of work |
| [AWS Emulator](aws-emulator.md) | Emulator facts, limits and Java set up |
| [AWS services](aws-services.md) | Services, free allowances and design rules |
| [Environments and secrets](environments-and-secrets.md) | Local and production, UAT later, accounts and secrets |
| [Module contract](module-contract.md) | What every module must provide |
| [Build and release](build-and-release.md) | Build conventions, CI, Maven Central and the website |

## Goals

1. **One interface per capability.** Application code asks for "the current user" or "a file store". It never calls an AWS SDK directly.
2. **The same build in every environment.** Local and production, and UAT later for teams, differ only in configuration.
3. **Runs fully on a laptop.** No internet and no AWS account needed, using AWS Emulator.
4. **Zero cost while small.** Every default fits inside AWS Always Free allowances.
5. **Thin wrappers over maintained libraries.** Standards and vendor SDKs do the work. OfficeCloud adds OfficeFloor integration and the generic interface.
6. **No Spring.** OfficeFloor alone, for fast start on Lambda.
7. **Simple enough for AI to wire in.** Each capability has a short, plain description an AI coding model can follow.
8. **Deployment comes from configuration.** Each module produces its own CloudFormation from its configuration. The application's template is assembled from the modules it uses. See [Deployment](#deployment-with-cloudformation).

## Not in scope

* Payments. That is OfficePayment, which builds on OfficeCloud.
* Azure, in the first release.
* Front end components, such as sign in screens. See [Open questions](#open-questions).

## Capabilities

| Capability | Generic interface | AWS service | Standard or library underneath | Local |
| --- | --- | --- | --- | --- |
| Configuration | Configuration | Systems Manager Parameter Store, standard parameters | AWS SDK for Java 2.x | AWS Emulator, or a local file |
| Secrets | Secrets | Parameter Store secure strings, AWS managed key | AWS SDK for Java 2.x | AWS Emulator, or generated values |
| Database | Standard JDBC `DataSource`, used through JPA | Aurora DSQL | JDBC, PostgreSQL driver, HikariCP, Hibernate, IAM token from the AWS SDK | PostgreSQL 16 in Docker, reached the same way, until AWS Emulator's DSQL runs JPA |
| Sign in | Current user | Cognito, Essentials tier | AWS SDK sign in, with tokens held in sessions on the server | AWS Emulator |
| File storage | File store | S3 | AWS SDK for Java 2.x | AWS Emulator |
| Email | Email sender, and later an email inbox the application answers customers from (open question 41) | SES | AWS SDK for Java 2.x | AWS Emulator |
| Hosting | None. The application is unchanged | Lambda, with a function URL reached only through CloudFront, with WAF rules, from `officecloud_lambda`. A front end adds its files to the same CloudFront distribution. ECS may come later for steady heavy traffic, as `officecloud_ecs`, with its own networking (open question 36) | OfficeCloud's own Lambda HTTP server, on `aws-lambda-java-core` | A plain Java web server, such as `officeserver_default` |
| Deployment | CloudFormation model, filled in while compiling | CloudFormation | CloudFormation template, deployed through change sets with AWS SDK for Java 2.x | The same model, created in AWS Emulator by `AwsEmulatorExtension` |

**Why these AWS services.**

* **Parameter Store, not Secrets Manager.** Standard parameters are believed to be free. Secrets Manager charges per secret per month.
* **Aurora DSQL.** A lasting free allowance of 100,000 DPUs and 1 GB of storage a month. Costs nothing when idle. Speaks PostgreSQL.
* **Cognito Essentials.** 10,000 monthly active users free. The Plus tier has no free allowance and must never be used.
* **Lambda.** Charged per request, with a standing free allowance.

All allowances must be checked against current AWS terms before release.

## How it fits OfficeFloor

Each capability is an OfficeFloor managed object.
A function declares what it needs as a parameter. OfficeFloor injects it.
The function never knows which cloud, or which environment, it runs in.

An illustration. The exact OfficeFloor API is settled during implementation.

```java
public class UploadReceipt {

    public void upload(CurrentUser user, FileStore files, EmailSender email, ReceiptUpload upload) {
        String key = files.put("receipts/" + user.getId() + "/" + upload.getName(), upload.getContent());
        email.send(Email.builder().to(user.getEmail()).subject("Receipt saved")
                .text("We saved " + upload.getName()).build());
    }
}
```

**Existing OfficeFloor modules to reuse.**

| Module | Use |
| --- | --- |
| `officeserver_default` | Runs the application as a plain server locally |
| `officejdbc_postgresql`, `officejdbc_hikari` | Database connections |
| `officeflyway` | Database migrations. DSQL compatibility must be checked |
| `officejwt`, `officeweb_security` | Token checks and access control for sign in |

**Not used: `officeserver_sam`.**
OfficeFloor's existing Lambda server is tied to AWS SAM and its event types.
OfficeCloud runs the application on Lambda with its own HTTP server implementation instead.
It takes the function URL event, hands the request to OfficeFloor's HTTP handling, and returns the response.
Deployment is plain CloudFormation, generated by OfficeCloud. No SAM transform or SAM tooling is needed.

**AWS SDK version.**
OfficeFloor's existing AWS modules, such as `officenosql_dynamodb`, use AWS SDK for Java 1.x.
OfficeCloud uses AWS SDK for Java 2.x only. Version 1.x is past end of support. Confirm the date with AWS.

## Deployment with CloudFormation

Each module knows what AWS resources it needs.
So each module describes its own part of the deployment, from its own configuration, while OfficeFloor compiles the application.
Nothing runs: compiling is enough.

**How it works.**

1. The application is configured as usual: which capabilities it uses, and their settings.
2. The deploy tool compiles the application with OfficeFloor, with a CloudFormation model from `officecloud_cloudformation` made available to the compile.
3. Each AWS module's managed object source, in `loadMetaData`, adds to the model what its configuration needs:
    * **Resources.** For example, a Cognito user pool, a DynamoDB table or an SES identity.
    * **Permissions.** The least IAM statements the running application needs for that module.
    * **Settings.** Values the running application needs, such as a user pool id, passed to the Lambda function as environment variables.
    * **Outputs.** Values to show or pass on, such as the application's address.
    * **Secrets.** Each secret the application needs, never its value: a key made on first deployment, or one the developer gives from their local secrets file. CloudFormation cannot create secure strings, so they are written after the stack.
    * **Steps.** Anything else CloudFormation cannot do, run around the change set.
4. Each component of the application describes itself with the plugin for its own build tools: OfficeFloor while compiling, a front end through a Vite plugin, and later other technologies the same way. Each writes its definition in one shared format, carried in what it builds.
5. One key command loads every component's definition, from folders of the repository or from built components, into one model. It works out the shared parts together, such as the distribution, the web ACL, the alarms and each application's role, and fails clearly when a shared limit is passed. Shared resources, such as one user pool, are described once, and differing ones are a conflict. See open question 44 in [decisions](decisions.md).
6. The API module, `officecloud_lambda`, adds a Lambda function, its function URL and one IAM role for each application, and turns WAF on. Each component adds its own WAF rules, such as sign in adding its rate rules. All APIs and the front end share one CloudFront distribution and one web ACL. AWS creates a web ACL for CloudFront only in `us-east-1`, so a deployment is three stacks: the web ACL in `us-east-1` first, then the application's own stack with the distribution, then the CloudFront plan and the alarm on requests in `us-east-1`, as they need the distribution. Each stack takes the outputs of the stacks before it as parameters. Work after deployment is saved as data, its type and settings, and the deployer runs it with the `AfterDeploymentType` the owning module registers through `ServiceLoader`.
7. The template is written out, so it can be read, reviewed and kept with the code.
8. It is deployed through a CloudFormation change set. The change set is shown in plain words before it runs.

**Testing from the same model.**
Tests register only `AwsEmulatorExtension`.
Compiling the test's application fills in the same model, and the extension creates those resources in AWS Emulator before the application opens.
So the infrastructure a deployment would create is what the tests run against.
Test data, such as users, and test only additions, such as reading emailed codes, are added on top.
The extension deploys the same template through the emulator's CloudFormation, which a spike showed works for the resource types OfficeCloud uses, so the template itself is tested. Gaps and steps are in open question 13 in [decisions](decisions.md).

**Names and settings.**
Module configuration names logical resources, not physical ids, as the stack creates the ids.
The running application reads the ids as settings: environment variables on AWS, values the extension supplies in tests.

**Why CloudFormation.**

* **Free.** No charge for AWS resource types.
* **Safe change.** Change sets show what will change before anything does. A failed deployment rolls back.
* **Clean removal.** Deleting the stack removes everything it created.
* **Readable.** The template is plain JSON or YAML that a technical person can review.
* **No extra tools.** Deployed from Java through AWS SDK for Java 2.x. No AWS command line, SAM or CDK install needed.

**Points to handle.**

* **Secrets are not in the template.** CloudFormation cannot create Parameter Store secure strings. Secrets are written through the API at deployment, from the developer's local secrets file. The template only grants read access to them.
* **Code upload.** The application's jar must be in S3 before the stack can use it. A small bootstrap stack creates a deployment bucket once per account. The jar is uploaded there, then the application stack refers to it.
* **Environments.** Production, and UAT when added later, are separate stacks, in separate accounts. Suggested: the same application and build, compiled per environment into its own concrete template, with per environment values as OfficeFloor override properties. See open question 37 in [decisions](decisions.md).
* **Cognito tier.** The user pool's tier is set to Essentials explicitly, never left to default. All user pool and app client settings come from `CognitoUserPoolSettings`, shared by the emulator set up and the template. See open question 28 in [decisions](decisions.md).

**How it is run.**
Two Maven plugins: `officecloud-maven-plugin`, whose goal `describe` writes each component's definition while it builds, and OfficeBuild's `officebuild-maven-plugin`, which assembles and deploys. As first planned, with two goals:

| Goal | Does |
| --- | --- |
| `template` | Writes the CloudFormation template for an environment |
| `deploy` | Uploads the code, writes secrets, and deploys the template through a change set |

OfficeAssistant calls the same Java API rather than the plugin.

## Environments

| | Local | UAT, later | Production |
| --- | --- | --- | --- |
| Where | Developer's laptop | An AWS account | A separate AWS account |
| Cloud services | AWS Emulator | Real AWS | Real AWS |
| Data | Sample data, recreated on each start | Test data | Real data |
| Secrets | Generated locally | Test keys | Live keys |

The environment is chosen by configuration only.
Local runs point the SDK clients at the emulator endpoint. UAT and production use normal AWS endpoints.

**Sign in from a front end.**

`CognitoHttpSecurity.addLoginEndpoints` adds these under a base path chosen by the application:

| Endpoint | Request | Response |
| --- | --- | --- |
| `POST <base>/login` | JSON `{"username", "password"}` | `200` JSON `{"subject", "username", "groups"}`, with the session id in an `HttpOnly`, `Secure`, `SameSite=Strict` cookie. `400` or `401` JSON `{"error"}`. `403` from another site |
| `POST <base>/logout` | The session cookie | `204`. Ends the session, signs out of every Cognito session and clears the cookie |
| `GET <base>/me` | The session cookie | `200` JSON `{"subject", "username", "groups"}`, or `401` |
| `POST <base>/login/mfa` | JSON `{"code"}` from the authenticator app, after `POST <base>/login` answered `202` `{"challenge": "MFA"}` | `200` as for `login`. `401` for a wrong code, which may be tried again |
| `POST <base>/login/password` | JSON `{"password"}`, after `POST <base>/login` answered `202` `{"challenge": "NEW_PASSWORD"}` on first sign in after an invitation | As for `login`, or `202` `{"challenge": "MFA"}`. `400` if the password is not acceptable |
| `GET <base>/captcha` | None | `200` ALTCHA challenge JSON, to solve before signing up. `404` when sign up is off |
| `POST <base>/signup` | JSON `{"username", "password", "email", "captcha"}`, the CAPTCHA solution | `202` JSON `{"codeSentTo"}`, a masked email. `400` if refused. `404` when sign up is off, the default |
| `POST <base>/signup/confirm` | JSON `{"username", "code"}` | `204`. `400` for a wrong code |
| `POST <base>/signup/resend` | JSON `{"username"}` | `202` |
| `POST <base>/users` | JSON `{"username", "email"}`, and the session cookie of a user with the administrator role | `201`, and Cognito emails a temporary password. `403` without the role |
| `POST <base>/password/forgot` | JSON `{"username"}`, a user name or verified email | `202`, the same for an unknown user |
| `POST <base>/password/reset` | JSON `{"username", "code", "password"}` | `204`. `400` for a wrong code or a password not accepted |
| `POST <base>/password/change` | JSON `{"password", "newPassword"}`, and the session cookie | `204`. `400` if the new password is not accepted, `401` if the current one is wrong |
| `GET <base>/mfa` | The session cookie | `200` JSON `{"enabled"}` |
| `POST <base>/mfa/setup` | The session cookie | `200` JSON `{"secret", "uri"}`, the `uri` for a QR code |
| `POST <base>/mfa/confirm` | JSON `{"code"}` | `204`, and MFA is on. `400` for a wrong code |
| `POST <base>/mfa/disable` | JSON `{"password", "code"}` | `204`, and MFA is off. `401` if either is wrong |
| `GET <base>/login/<provider>` | Optional `return` query parameter, a path on this site | `303` to Cognito's hosted sign in for the provider, such as `google`, with a short lived `SameSite=Lax` cookie holding the encrypted `state` and PKCE verifier. `404` for an unknown provider |
| `GET <base>/callback` | `code` and `state` from Cognito, and the sign in cookie | `200` page that moves the browser on to the return path, with the session cookie when signed in, or `signin=failed` added when not |

**Sessions held on the server.**
The app client secret stays on the server, and so does every token.
On sign in the server stores the tokens in a session in the key value store from `officecloud_dynamodb` and sets one `HttpOnly` cookie holding a session id and a session secret. The table is keyed by the session id. The session secret is never stored. The tokens are encrypted with a key derived from both the session secret and a secret key in Parameter Store, so reading them needs the table, the secret key and the browser's cookie together.
The browser never sees a token, and requests carry the cookie, not a bearer token.
The front end knows it is signed in when `GET <base>/me` returns `200`.
In TanStack, a Query `me` query feeds a Router `beforeLoad` guard. No sign in library is needed.
The server refreshes expired access tokens itself, with the client secret.
Sign out deletes the session, so it takes effect at once. A session also ends after 7 days unused, and after 30 days in any case.
Requests from another site that would change data are refused, using the browser's `Sec-Fetch-Site` header or the `Origin` checked against the application's configured origins.
The front end and the API share one origin.
Password guessing is slowed by WAF rate rules on sign in and on code requests and checks, included in the CloudFront Free plan, and by Cognito's own lockout of each user.
Sign in through Google, Facebook, Apple, Amazon and LinkedIn is built, through Cognito's hosted sign in with the server running the code flow. Each provider is a `SignInProvider`. Any other OpenID Connect provider is added with `OpenIdConnectSignIn`. LinkedIn and other OpenID Connect providers are charged above 50 users a month.
Users may turn on MFA with an authenticator app. Text messages are never used.
Password users are invited by an administrator, or sign themselves up after solving a CAPTCHA when the application turns that on. They sign in by user name or verified email, and can reset or change their password.
See open questions 5, 15, 16, 21, 22, 24, 26, 27, 29, 30, 32 and 33 in [decisions](decisions.md).

**Working with AWS Emulator.**

* It serves HTTPS on 127.0.0.1:9297 with a self signed certificate that changes on every start.
* Java cannot use the emulator's trust store directly, because it replaces the JDK's own. `officecloud_awsemulator` instead gives each SDK client trust managers for this run's certificate only. The JVM trust store is not changed. Whether the running application needs a trust store copy is still for milestone 1.
* AWS SDK 2.x needs host prefix injection turned off when talking to the emulator.
* Data is held in memory only. Tables, buckets and sample data must be recreated on every start.
* It does not check permissions. A missing permission only shows on real AWS.

OfficeCloud handles all of this, so a developer only sets "local".

## Security

* **Secrets never appear in logs, error messages, `toString` output or code.** A secret is held in a dedicated type that does not print its value.
* **Least access.** Each capability declares the AWS permissions it needs, as an IAM policy fragment. It asks for nothing more.
* **Credentials come from the standard AWS chain.** OfficeCloud never stores them.
* **Sign in is never hand written.** Cognito does the sign in, called through the AWS SDK. Tokens stay on the server, so their signatures are not checked. See open question 21 in [decisions](decisions.md).
* **Sign in never reveals whether a user exists.** Cognito's prevent user existence errors is on, and `CognitoLogin` gives one message for an unknown user and a wrong password. Passwords are at least 12 characters, and the last 5 may not be reused. See open question 28 in [decisions](decisions.md).
* **Optional MFA with an authenticator app.** Free on Essentials. Turning it off needs the password and a code. See open question 30 in [decisions](decisions.md).
* **Password guessing is limited outside the application.** Suggested default: WAF rules on the CloudFront Free plan limit sign in, email sending and code checking requests from each IP address, and Cognito locks out a user after repeated failures. See open question 27 in [decisions](decisions.md).
* **Generated applications change data only through POST, PUT, PATCH or DELETE,** and follow the other [rules for generated applications](module-contract.md#13-rules-for-generated-applications).
* **Busy, not broken.** When the sessions table's capacity is used up, sign in answers `503` with `Retry-After`, not an error page. The free default handles about 5 signed in requests a second, with bursts. See open question 24 in [decisions](decisions.md).
* **Nothing sensitive in logs or error pages.** OfficeFloor logs only unhandled errors. OfficeCloud's errors and `toString` output never hold a secret, token, code or cookie. Suggested: stack traces are not sent to browsers outside local runs, and logs are kept for 30 days. See open question 31 in [decisions](decisions.md).
* **Dependency scanning, a software bill of materials and signed releases** for every release.
* **No telemetry.** The emulator's telemetry is turned off in local and test use.

## Module layout

Maven Central limits each organisation's monthly file count, and all OfficeFloor projects share one organisation.
Fewer, larger modules keep releases small.

Decided so far: `bom` and `officecloud` as the parent build, `officecloud_awsemulator` for emulator test support, `officecloud_secrets` for secrets, `officecloud_database` for the database through JPA, `officecloud_dynamodb` for the key value store, and `officecloud_authentication` for sign in. The rest is a suggested default.

| Module | Contents |
| --- | --- |
| `bom` | Parent of every module. Versions, and imports of OfficeFloor's BOM and the AWS SDK for Java 2.x BOM. Drives the reactor, as in OfficeFloor |
| `officecloud` | The root `pom.xml`. Lists the modules and holds shared build plugins |
| `officecloud_awsemulator` | Test support. `AwsEmulator` starts the emulator, installed or in Docker, and keeps it running, for the tests and for OfficeBuild's running of an application. It builds the AWS Emulator Docker image, and has JUnit 5 extensions that start it or connect to it, give AWS SDK clients set up for it, and deploy the template the tests' applications describe. `JavaLambdaContainer` runs a Java function in AWS's Lambda image next to the emulator, and `LocalFunctionUrl` reaches it over real HTTPS, optionally serving a front end on the same origin. The emulator is left running between test classes and runs, cleaned at the first start of each run |
| `officecloud_secrets` | The `Secrets` interface, its `Secret` type, `SecretsManagedObjectSource` reading Parameter Store secure strings, and `SecretsExtension` to load secrets into AWS Emulator for tests |
| `officecloud_database` | `DatabaseDataSourceManagedObjectSource`, a pooled `DataSource` to DSQL signing in with SDK tokens, for OfficeFloor's Hibernate JPA. `LocalDatabaseExtension` for tests |
| `officecloud_dynamodb` | The generic `KeyValueStore` interface, `KeyValueStoreManagedObjectSource` keeping it in a DynamoDB table, `DynamoDbClientManagedObjectSource` for direct use of the AWS SDK client, and `DynamoDbExtension` to create tables in AWS Emulator for tests |
| `officecloud_authentication` | `CognitoLogin` for sign in, refresh and sign out, `CognitoSessions` holding tokens on the server, `CognitoHttpSecurity` to sign requests in from the session cookie, `CognitoClaims` as the current user, standard sign in endpoints, sign in through third party providers in the `provider` package, `CognitoUserPoolSettings` for the user pool and app client, and MFA with an authenticator app, invitations by an administrator, sign up with a CAPTCHA behind the generic `Captcha` interface, password reset, and `CognitoExtension` with `LocalHostedLogin`, `Totp`, `CognitoMailbox` and `AltchaSolver` for tests. Simpler than Spring Security |
| `officecloud_email` | The generic `EmailSender` interface and `Email`, `EmailSenderManagedObjectSource` sending through SES, `SesAccountSettings` so addresses that bounce or complain are not mailed again, and `EmailExtension` with `ReceivedEmail` to verify a domain and receive sent email in AWS Emulator for tests. Optional, as SES charges for every email |
| `officecloud_storage` | The generic `FileStore` interface, `FileStoreManagedObjectSource` keeping files in a private S3 bucket it describes while compiling, with presigned addresses so large files go directly between the browser and S3. Tested with only `AwsEmulatorExtension`. Optional, as S3 charges for storage |
| `officecloud_api` | The generic interfaces. No cloud dependencies |
| `officecloud_cloudformation` | The CloudFormation model each module fills in while compiling, and writing it as a template |
| `officecloud_lambda` | The Lambda HTTP server, `OfficeCloudLambda`, with handler `net.officefloor.cloud.lambda.OfficeCloudLambda::handleRequest`. It takes function URL events, payload version 2.0, with no `aws-lambda-java-core` needed, sends each cookie separately, never sends stack traces, logs nothing about requests, and refuses response bodies over 4 MB, as Lambda allows 6 MB once base64 encoded. Off Lambda it hands over to OfficeFloor's own HTTP server. Tested in the JVM, and end to end in AWS's Lambda Java image. `LambdaDeployment` describes its hosting while compiling for a deployment, see open question 39 in [decisions](decisions.md): the function, role, log group, function URL, its origin on the shared CloudFront distribution, `FrontDoor`. `UsageEndpoint` records how the front end is used, at `POST /api/alive`, as a line of JSON for each event in the function's log, see Usage metrics in [decisions](decisions.md). Still to build: the WAF rules and the CloudFront Free plan |
| `officecloud_ecs` | Later, if needed. The choice to `officecloud_lambda`: container hosting with its load balancer, networking, task role and the same WAF rules |
| `officecloud_watch` | Later. Gathers what each component's CloudWatch alarms report and turns it into alerts the owner can act on, in plain words, with what to consider and a way to get help. See open question 42 in [decisions](decisions.md) |
| `officecloud_aws` | The other AWS implementations, the deploy tool, emulator support and trust store handling |
| `officecloud_test` | JUnit support: reset data, and the conformance test suite. Starting the emulator is in `officecloud_awsemulator` |
| `officebuild_deployer` | Deploys an application into an AWS account from the files the key command writes, through CloudFormation change sets, and removes it again. Java API `Deployer`, used by the Maven goals and later OfficeAssistant. Uploads each component's built artifact: a function's code archive to a code bucket in a small stack of its own, and a front end's files to its bucket. Gives each stack the outputs of those before, gives the application its address once CloudFront does, writes the secrets, runs the work after deployment. Removing empties the buckets, turns off the database's deletion protection, and deletes only the secrets the application declared. Signs in through a profile, such as one from `aws login` or IAM Identity Center. Setting up the AWS accounts themselves is OfficeCloud's too, a setup step still to build, open question 45 in decisions |
| `officebuild_mcp` | An MCP server any AI agent can use, running in OfficeAssistant's container and reached by the AI container over the Docker network, in the application's project: `java -jar officebuild_mcp-<version>-server.jar <project folder>`. It coordinates the MCP servers of the application's other components, such as a front end, listed in `officecloud.json`, starting each as a child, passing their tools through named by component, and building each through the agreed tool `officecloud_build`. Tools `check`, building and testing every component then the back end, `build`, `deploy`, which builds every component first, `destroy` and `add_user`, each running the OfficeCloud goals with Maven in the module that configures the application, and answering in plain words with what the agent needs next, such as the address. Progress is reported while Maven runs. Passwords are typed by the person on a page of the server's own on the container's `127.0.0.1`, behind an unguessable address that answers once, shown in OfficeAssistant's Chromium browser through xpra. They reach Maven only as environment variables, never through the AI model |
| `officecloud_maven_plugin` | Artifact `officecloud-maven-plugin`. Goal `officecloud:describe` writes an OfficeFloor application's component definition into its jar while building, compiling the application in a JVM of its own with the application's class path, as OfficeFloor compiles generated code that must see it. Settings given to the build as `-Dofficecloud.*` are passed on. Its other goals moved to OfficeBuild's `officebuild-maven-plugin`, described here until OfficeBuild has its own design. The key command, goal `officebuild:assemble`, puts the application together from its components' definitions and writes the stacks and their manifest to `target/officebuild/<environment>`. Goal `officebuild:deploy`, run in the back end's project, runs the key command, packages that project's code archive with its classes at the top and its libraries in `lib/`, the same archive for the same build, then deploys with `officebuild_deployer`, writing the address to `deployed.json`. Goal `officebuild:destroy` removes it again. Both take `officebuild.application`, `officebuild.region` and `officebuild.profile`. Secrets to provide come from environment variables named `OFFICECLOUD_SECRET_<NAME>`. What the work after deployment asks, such as the first administrator's user name and password, comes from environment variables such as `OFFICECLOUD_ADMINISTRATOR_PASSWORD`, or is asked at the terminal, a password never shown and typed twice. Goal `officebuild:user` adds a user to the deployed application, or sets a new password for one, optionally as an administrator, with no email |
| `frontend/vite-plugin` | npm package `@officefloor/officecloud-vite`. Describes a front end's infrastructure while Vite builds it, writing its definition into the bundle: its private bucket, origin access control, the CloudFront Function for its own routes, its place as the default origin, and its content security policy sources. Adds `alive.js` to the built page, recording how the front end is used, sent only to the application's own `/api/alive`, turned off with `alive: false`. Works in any Vite build, including TanStack's |
| `tutorials` | Runnable tutorial projects. Not released to Maven Central |

If `officecloud_aws` grows too large for fast Lambda start, split it per capability later.

Suggested Maven coordinates: group `net.officefloor.cloud`, version starting at `1.0.0`. See [Open questions](#open-questions).

## Testing

1. **Unit tests** run against AWS Emulator, started by `officecloud_awsemulator`'s `AwsEmulator`, installed or in Docker. Applications the tests compile describe their infrastructure, and `AwsEmulatorExtension` deploys that template through the emulator's CloudFormation before the application starts, then deletes the stack. The emulator is left running between test classes and test runs, as starting it is the slowest step, and the first start of each run replaces it so every run begins clean. Set `officecloud.emulator.stop` to `true` to stop it after each test class, such as in CI.
2. **Conformance tests.** One suite per capability. It must pass against AWS Emulator and against a real AWS test account. Passing both is the evidence that local testing can be trusted.
3. **Hosting tests,** at three levels.
    * **Mock server.** OfficeFloor in the test's JVM, for fast tests of functions and endpoints.
    * **Lambda HTTP server in the JVM.** Function URL events go into the handler and responses come out, testing the translation to and from Lambda's format.
    * **Lambda in Docker.** The real jar in AWS's Lambda Java image, reached through a local function URL over real HTTPS, and reaching AWS Emulator, for end to end tests such as from a browser. The local function URL can also play CloudFront's part, serving the built front end and routing `/auth/*` and `/api/*` to the function. How the container reaches the emulator is in [AWS Emulator](aws-emulator.md).
    * The same tutorial application also passes its tests on Lambda in AWS, with no code change.
4. **Template tests.** Each module's part of the model is checked from configuration alone, by compiling, without AWS. The assembled template is validated, and its IAM statements checked for least access.
5. **Continuous integration** on GitHub Actions. AWS Emulator runs in Docker, or natively on Linux runners through `AwsEmulatorConnectExtension`.
6. **Real AWS runs** on a schedule, using short lived credentials through GitHub's OIDC sign in to AWS. Never stored keys. Each run deploys a test stack, runs the conformance tests, then deletes the stack. Whole applications are also checked end to end in a separate repository, OfficeCloud Check, with the same Playwright tests locally and in AWS.

## Website and tutorials

cloud.officefloor.net is built and published the same way as officefloor.net:

* Maven site, with the same skin as officefloor.net.
* Published to GitHub Pages by a GitHub Actions workflow, with the custom domain cloud.officefloor.net.
* DNS: a `cloud` record pointing to GitHub Pages. It does not exist yet.

First tutorials:

1. Getting started: an OfficeFloor application running locally against AWS Emulator.
2. Configuration and secrets.
3. Storing data in Aurora DSQL.
4. Signing users in with Cognito.
5. Storing files in S3.
6. Sending email with SES.
7. Running the same application on Lambda.
8. Deploying with CloudFormation, from configuration.

Each tutorial is a runnable project in `tutorials`, tested in the build, so the site never shows broken code.

## Milestones

| # | Milestone | Done when |
| --- | --- | --- |
| 0 | Repository | Public repository, Apache 2.0 licence, parent build, CI building on JDK 17 |
| 1 | Emulator spike | Answers: does Java work with the emulator certificate, is DSQL emulated, how well is Cognito emulated, how well does the emulator handle CloudFormation. The answers shape everything after |
| 2 | Deployment and Lambda | The CloudFormation model filled in while compiling, the test extension creating it in AWS Emulator, the template writer, bootstrap stack, change set deployment and the Lambda HTTP server. A hello world application deploys to AWS from configuration, and runs locally as a plain server, with no code change |
| 3 | Configuration and secrets | Both interfaces, AWS implementations, their part of the model and conformance tests. Every later capability uses them |
| 4 | Database | DSQL through JDBC and JPA with IAM token sign in. Locally PostgreSQL 16 until AWS Emulator's DSQL runs JPA. Known DSQL gaps documented |
| 5 | Sign in | Current user from Cognito access tokens, locally and on AWS. Hosted sign in pages once the emulator supports them |
| 6 | File storage and email | S3 and SES |
| 7 | Cold start | Cold start measured on Lambda, with and without SnapStart |
| 8 | First release | Site live at cloud.officefloor.net with tutorials. Version 1.0.0 on Maven Central |

Deployment and Lambda come early, because every capability adds its infrastructure to the model.
Configuration and secrets come next, because every other capability reads its settings through them.

## Open questions

Open questions and every decision made so far are kept in [decisions](decisions.md).

## Sources

* [AWS Emulator user guide](https://docs.aws.amazon.com/emulator/latest/userguide/what-is-service.html)
* [AWS Emulator repository](https://github.com/aws/aws-emulator)
* [Aurora DSQL pricing](https://aws.amazon.com/rds/aurora/dsql/pricing/)
* [Amazon Cognito pricing](https://aws.amazon.com/cognito/pricing/)
* [Maven Central publishing limits](https://central.sonatype.org/publish/maven-central-publishing-limits/)
