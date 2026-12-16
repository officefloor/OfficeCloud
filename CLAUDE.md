# OfficeCloud

Cloud services for OfficeFloor applications: configuration, secrets, database, sign in, file storage and email.
Each module also produces its own CloudFormation from its configuration, so an application's deployment is assembled from the modules it uses.

Public repository: https://github.com/officefloor/OfficeCloud. Licence: Apache 2.0.

## Read first

| Document | What it holds |
| --- | --- |
| [docs/design.md](docs/design.md) | The design: purpose, capabilities, deployment, modules, testing, milestones |
| [docs/decisions.md](docs/decisions.md) | Every decision made so far, and the open questions with suggested defaults |
| [docs/milestone-1-emulator-spike.md](docs/milestone-1-emulator-spike.md) | The next piece of work, step by step |
| [docs/aws-emulator.md](docs/aws-emulator.md) | AWS Emulator facts, limits and how Java must be set up for it |
| [docs/aws-services.md](docs/aws-services.md) | The AWS services used, their free allowances and design rules |
| [docs/environments-and-secrets.md](docs/environments-and-secrets.md) | Local and production, UAT later, AWS accounts, and where secrets live |
| [docs/module-contract.md](docs/module-contract.md) | What every OfficeCloud module must provide |
| [docs/build-and-release.md](docs/build-and-release.md) | Build conventions, CI, Maven Central limits and the website |

## Where this fits

OfficeCloud is one of the projects built on OfficeFloor, in this order:

1. **OfficeCloud.** This repository. Cloud capabilities for applications, and the CloudFormation model each describes itself in.
2. **OfficePayment.** Stripe, then PayPal, then Square. Builds on OfficeCloud for configuration and secrets. Others, such as OfficeBooking, follow.
3. **OfficeBuild.** `~/OfficeBuild`. The tools on top: assembling, deploying, the MCP servers, running applications locally on AWS Emulator, and setting up AWS accounts. Depends on OfficeCloud, never the other way.
4. **OfficeAssistant.** An assistant that runs on a person's laptop, driven by voice or typing. It runs as two Docker containers: `officeassistant`, with the web interface, OfficeBuild's MCP server and command line tools, and Chromium browser; and `officeassistant-ai`, the chosen AI provider's image. OfficeAssistant has no MCP server of its own. OfficeBuild provides the MCP server, contained in OfficeAssistant's image, which coordinates OfficeBuild's tools and every component's MCP server, so each operation is plain and fixed. It writes OfficeFloor applications on OfficeCloud and OfficePayment, tests them locally against AWS Emulator, and deploys them into the person's own AWS account through the buttons Happy with changes, Prepare release and Push live. It asks the person, never the AI, for passwords, approvals of terms and costs, and signing in. OfficeBootstrap, its own repository, installs Docker and xpra, starts both containers from pinned image versions, and shows the browser through xpra. The architecture is in OfficeAssistant's `docs/architecture.md`.

OfficeCloud must stay general purpose. Any OfficeFloor developer can use it on its own. It must not depend on OfficePayment, OfficeBuild or OfficeAssistant. Its tests, including those on AWS Emulator, never need OfficeBuild.

The people OfficeAssistant serves are often non technical, and the promise is that nothing costs money while an application is small.
So every default in OfficeCloud must fit inside AWS Always Free allowances, and nothing may surprise a user with a bill.

## OfficeFloor

* Source: `~/OfficeFloor` locally, and https://github.com/officefloor/OfficeFloor.
* Version used: 4.1.0, built on this computer by OfficeBootstrap's `build-all.sh` until it is released. The latest on Maven Central is 4.0.2, group `net.officefloor`.
* Java 17 is the lowest supported version. Code must compile and run on JDK 17.
* Maven 3.9.x. Source is tab indented. Match the surrounding style.
* Good examples of managed object sources to follow:
    * `~/OfficeFloor/persistence/officejdbc/src/main/java/net/officefloor/jdbc/`
    * `~/OfficeFloor/persistence/officenosql_dynamodb/src/main/java/net/officefloor/nosql/dynamodb/`
* Tutorials, including cloud ones: `~/OfficeFloor/tutorials/cloud/`.

## Rules

* **No Spring** in OfficeCloud. OfficeFloor alone, for fast start on Lambda.
* **AWS SDK for Java 2.x only.** Never 1.x, even though older OfficeFloor modules use it.
* **Do not use `officeserver_sam`.** OfficeCloud has its own Lambda HTTP server.
* **No SAM, CDK or AWS command line** at deployment. Plain CloudFormation, deployed from Java through change sets.
* **Never AWS Secrets Manager** by default. It charges per secret. Use Parameter Store secure strings.
* **Never Cognito Plus.** It has no free allowance. Set the Essentials tier explicitly.
* **Secrets never appear** in logs, error messages, `toString` output, code, templates or repositories.
* **Least access.** Each module declares only the IAM permissions it uses.
* **Every capability runs locally** against AWS Emulator, with no internet and no AWS account.
* **All dependencies must be Apache 2.0 compatible.**
* **No telemetry.** Turn the emulator's telemetry off.

## Writing style for documents and replies

* Short sentences.
* No dashes of any kind in prose, including em dashes and hyphens used as separators. Use commas, colons, full stops or a new sentence. Compound words are written as separate words, such as "non technical" and "self signed".
* Plain words over jargon.
* Code identifiers and file names keep their real spelling.

## Recording decisions

When a decision is made in a session, record it before moving on:

1. Add it to the Decided table in [docs/decisions.md](docs/decisions.md).
2. Remove or update the matching open question.
3. Update every other document the decision affects, including [docs/design.md](docs/design.md).

Suggestions that have not been agreed go in as suggested defaults, never as decisions.

## Building

* `build-local.sh` builds this repository and puts what it makes where local development takes it from, running no tests. `test-local.sh` runs its tests, against every part as built locally. OfficeBootstrap's `build-all.sh` runs them for every repository, in order, so how this repository builds and tests is decided here, in these two scripts.

## Status

Build skeleton in place: `bom`, the root `pom.xml`, `officecloud_cloudformation`, `officecloud_awsemulator`, `officecloud_secrets`, `officecloud_database`, `officecloud_dynamodb`, `officecloud_email`, `officecloud_storage`, `officecloud_authentication`, `officecloud_lambda` and `officecloud_maven_plugin`. The deployer, the MCP server and the goals that assemble and deploy moved to [OfficeBuild](https://github.com/officefloor/OfficeBuild), `~/OfficeBuild`, on 1 December 2026. `officecloud_cloudformation` holds the CloudFormation model modules describe their infrastructure in while OfficeFloor compiles, and the shared format each component's definition is written in. `frontend/vite-plugin` describes a front end while Vite builds it, writing its definition into the bundle, so the key command puts front end and back end together. `officecloud_maven_plugin` writes an OfficeFloor application's definition into its jar while building, `officecloud:describe`. Its `officecloud:description` completes and checks a component's description for the AI, `META-INF/officecloud/description.json` and `description.md`, putting in the guide's snippets from the component's example application and working out the AWS services by compiling it. Authentication, the key value store, the database, email, storage and hosting describe themselves. The database was described on 16 December 2026. Secrets waits on open question 52 of [decisions](docs/decisions.md). See item 10 of the [module contract](docs/module-contract.md). The plugin depends on no component, even in its tests, as each component's build runs it, so its `describe` goal is tested in `officecloud_lambda`. OfficeBuild's key command, `officebuild:assemble`, puts an application together from those definitions, checks the shared parts, and writes the stacks to deploy. `officecloud_awsemulator` starts AWS Emulator in Docker for JUnit 5 tests, leaves it running between tests, and deploys the template the tests' applications describe. `officecloud_secrets` provides secrets as a managed object, tested against the emulator. `officecloud_database` provides a DSQL `DataSource` for JPA, signing in with AWS SDK tokens, tested locally against PostgreSQL 16 until the emulator's DSQL can run JPA. Its schema is made only by the Flyway migrations in `db/migration`, with Redgate's `flyway-database-dsql`, saved in the deployment while compiling and applied once for each deploy, and applied as the application starts locally, refusing what DSQL refuses. Hibernate only checks the schema, with `validate`. `officecloud_dynamodb` provides a generic `KeyValueStore` kept in DynamoDB, and the `DynamoDbClient` for more complex work, tested against the emulator. `officecloud_email` sends email through a generic `EmailSender`, using SES, tested against the emulator by receiving the sent email. `officecloud_storage` stores files in S3 through a generic `FileStore`, with large files going directly between the browser and S3. `officecloud_authentication` signs users in with Cognito and keeps the tokens in sessions held on the server, with only a session id cookie in the browser, tested against the emulator. `officecloud_lambda` runs an application on Lambda behind a function URL through `OfficeCloudLambda`, OfficeCloud's own Lambda HTTP server, and runs it as a plain web server when not on Lambda, tested with function URL events in the JVM, and end to end in AWS's Lambda Java image next to the emulator, reached over real HTTPS through a local function URL. It describes its hosting while compiling: the function, its role holding every module's statements, its log group, and its function URL behind the shared CloudFront distribution, with WAF always on, the rules each component adds, the CloudFront Free plan and an alarm when requests grow, in stacks of `us-east-1` deployed before and after the application's own. Build with `mvn -f bom/pom.xml install`. Modules are built in this order: secrets, database (JPA), key value store, email, file storage, then sign in, then Lambda hosting. Sign in reads its Cognito details through secrets and keeps its sessions in the key value store. Also: [milestone 1, the emulator spike](docs/milestone-1-emulator-spike.md), starting with a Cognito test against AWS Emulator in `officecloud_authentication`.
