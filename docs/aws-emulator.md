# AWS Emulator

AWS Emulator stands in for AWS on a laptop and in CI.
AWS released it on 11 November 2026. It is free and open source.
Facts below were checked on 26 November 2026. Recheck anything that matters, as it changes fast.

## Why it matters

* No AWS account is needed while building.
* Testing costs nothing and cannot produce a bill.
* Faults are found before they reach a live application.

## Facts

| Fact | Detail |
| --- | --- |
| Licence | CC0 1.0, public domain. Its bundled third party code is Apache 2.0. Free to bundle |
| Cost | No fee |
| Coverage | More than 200 AWS services, generated from AWS's published API models |
| Linux | Runs natively. RPM or Debian package, x86_64 or aarch64 |
| Windows and macOS | Runs only in Docker |
| Docker image | None published. Build one from a short Dockerfile that installs the Linux package |
| Memory | About 160 MiB idle. AWS's Docker example caps it at 2 GiB |
| Endpoint | HTTPS on 127.0.0.1:9297 with a self signed certificate |
| Credentials | New keys generated on every start, written under `~/.aws/emulator/<port>/` |
| Health check | `GET /__admin/health` returns `ok` |
| Data | Held in memory only. Everything is lost when it stops |
| Account and Region | One account and one Region per running emulator |
| Telemetry | On by default. Can be turned off. OfficeCloud must turn it off |
| Releases | Several a day. Security fixes only in the latest release |
| Unsupported calls | Return `501 Not Implemented`, so gaps are visible |
| Resource endpoints | Resources such as DSQL clusters get their own port. In Docker, set `EMULATOR_LISTENER_PORT_RANGE` and publish the same range on 127.0.0.1. Ports are taken in creation order. The API does not report them |
| Cognito | Pools, clients with secrets, password sign in, refresh, sign out and groups work. Tokens are signed and the JWKS is served at `<issuer>/.well-known/jwks.json`, with the issuer the emulator's own address, `https://127.0.0.1:<port>/<pool>`, before 1.0.1170 and again from 1.0.1244, and AWS's own, `https://cognito-idp.<region>.amazonaws.com/<pool>`, between. So sign in accepts either when run locally. OAuth2 endpoints for hosted pages do not work yet |
| SQL endpoints | SQLite behind PostgreSQL's simple query protocol. Fine for `psql`. JDBC with parameters and JPA do not work yet. Shared by DSQL, RDS, Redshift and Lightsail |

## Java and the certificate

OfficeFloor runs on Java, so this matters.

* Java does not read the emulator's `ca.pem`. The emulator writes a `truststore.p12` for Java instead.
* Pointing the JVM at that trust store replaces the JDK's own. Calls to any other HTTPS site then fail.
* The fix in tests: give each SDK client trust managers for this run's `ca.pem` only. `officecloud_awsemulator` does this.
* The other fix: copy the JDK trust store, add the emulator certificate to the copy, and use the copy.
* The certificate changes on every start. The copy must be rebuilt each time.
* AWS SDK for Java 2.x also needs host prefix injection turned off when talking to the emulator.

OfficeCloud must handle all of this. A developer should only have to say "local".

## Starting it

`AwsEmulator` in `officecloud_awsemulator` starts it, for the tests' extensions and for OfficeBuild's running of an application, so the two are kept the same:

* The installed emulator if there is one, as in OfficeAssistant's image, otherwise in Docker. `officecloud.emulator.mode`, or `OFFICECLOUD_EMULATOR_MODE`, chooses `installed` or `docker`. A Lambda function container joins the emulator's container, so needs Docker.
* Only on loopback, with telemetry off. Its files are in `~/.aws/emulator/<port>`. The installed emulator's process identifier is kept there, so it is found again, and trusted only while it names a running emulator, as an identifier is used again once its process ends. A start first stops whatever an earlier start left. It is started through a shell that ends at once, so it belongs to no process started here, and stopping them, such as a run of an application and all it started, leaves it running.
* Kept running between uses, so each starts quickly. An emulator already answering on the port is used as it is.
* It has no reset. So whoever uses it removes what they deployed: the tests' extensions remove the stacks, stand ins and secrets they deployed after each test class, and OfficeBuild removes the application before deploying it again. Each test run's first start restarts it clean. `restart` gives a clean emulator, and `stop` removes it.

## Limits that shape the design

**Data is lost on every restart.**
Tables, buckets, parameters and sample data must be recreated on every start.
Each module's local setup should create its resources and seed sample data.

**Java Lambdas do not run in the emulator.**
Checked by trying: the emulator runs Python and Node functions only, and refuses `java21`, `provided.al2023` and container images. It does not create `AWS::Lambda::Url` either.
So OfficeCloud runs the Java function itself, in AWS's Lambda base image, `public.ecr.aws/lambda/java:21` (Corretto 21). The image holds the Java runtime client and the Runtime Interface Emulator, both Apache 2.0, which start the function, keep the JVM warm between calls and pass each event to the handler.
A spike on 28 November 2026 showed this works against the emulator:

* The application's jar and its libraries go in `/var/task` and `/var/task/lib`. A plain handler class works without `aws-lambda-java-core`.
* The Lambda container runs in the emulator container's network, `--network container:<emulator>`, so `https://localhost:9297` reaches the emulator. Reaching it by container name fails, as the emulator's certificate only names `localhost`, `127.0.0.1` and `::1`.
* The Runtime Interface Emulator listens on a port the emulator container publishes, set by `--runtime-interface-emulator-address`, as a container sharing another's network cannot publish ports of its own. The emulator uses its listener ports, 9298 to 9307, for itself, so the emulator container also publishes the next port, 9308, for a Lambda function.
* The AWS SDK reaches the emulator from `AWS_ENDPOINT_URL`, with the run's credentials in `AWS_ACCESS_KEY_ID` and `AWS_SECRET_ACCESS_KEY`.
* The JVM must trust the JDK's own certificates plus the emulator's CA, as one trust store given by `JAVA_TOOL_OPTIONS`. `JavaLambdaContainer` builds it for each run.
* Settings reach the function as environment variables, as on AWS.
* The first call took about 1.1 seconds, including JVM start. Later calls took about 10 ms.

Limits: one request at a time, no memory limit and no SnapStart. So it checks behaviour, not timing or load.
The Runtime Interface Emulator answers only Lambda's invoke call, `POST /2015-03-31/functions/function/invocations`, not function URL requests. So OfficeCloud's test support adds a local function URL: an HTTPS server turning real requests into function URL events and back.

The emulator's CloudFormation creates the role, log group, CloudFront origin access control and distribution the Lambda module describes. The function, its URL and its permissions are stand ins in the copy deployed to the emulator, as the function runs in Docker instead.

Checked by trying: the emulator's CloudFormation also creates a WAF web ACL of scope `CLOUDFRONT` with a rate rule, a distribution using it through `WebACLId`, an SNS topic, and a CloudWatch alarm on CloudFront's `Requests`. It refuses `AWS::PricingPlanManager::Subscription` as an unrecognised type, so the CloudFront plan is a stand in. The emulator has one Region, so the stacks of `us-east-1` deploy to the same emulator as the application's own. The rate rule itself, and the plan, are tested only on AWS.

Checked by trying, for a front end: the emulator's CloudFormation creates the private bucket, origin access control for S3, a CloudFront Function and a response headers policy, and `Ref` of the policy gives its id. But the policy and the function are then missing from the emulator's CloudFront API, so a distribution using them fails with "The specified response headers policy does not exist". The CloudFront API itself creates a response headers policy. So deploying a front end to the emulator needs stand ins creating both through the CloudFront API. Nothing deploys a front end to the emulator yet. Running an application locally, with OfficeBuild's `officebuild:run`, needs none of it: every front end resource is marked as left out locally, and `LocalFunctionUrl` serves the built files instead. See Running locally in the Component definitions row of [decisions](decisions.md).

Built in `officecloud_awsemulator`, package `lambda`: `JavaLambdaContainer` runs a handler in the image this way, and `LocalFunctionUrl` is the local function URL, which can also serve a built front end on the same origin, as CloudFront does. `officecloud_lambda`'s `OfficeCloudLambdaDockerTest` runs an application end to end with them: over real HTTPS, in the Lambda image, keeping its data in DynamoDB and S3 in the emulator. The test also keeps files in S3, in the bucket named by the stack's setting. S3 needs path style addresses away from AWS, as bucket host names only resolve on AWS, so `S3Connect` uses path style whenever an endpoint is given, by a test deployment or by `AWS_ENDPOINT_URL_S3` or `AWS_ENDPOINT_URL`. Modules must not decide how to reach the emulator only from the test deployment, as a Lambda container has none.
**S3 refuses browsers from another site.**
Checked by trying, on 1.0.825: a signed upload or download address from S3 is refused as soon as the request carries a browser's `Origin` header, which every upload from a page does. The answer is `403 InvalidAccessKeyId` or `SignatureDoesNotMatch`, so it looks like a problem with keys. AWS allows these requests through the bucket's CORS rules. The emulator answers the CORS check itself correctly. Tracked as [aws/aws-emulator#51](https://github.com/aws/aws-emulator/issues/51) and [#26](https://github.com/aws/aws-emulator/issues/26).
So `LocalFunctionUrl.Configuration.storage` serves the emulator's S3 on the application's own origin, under `/.local/s3/`, and points the addresses the function gives out there. It passes on only the method, path, query, body and S3's own headers, never cookies. The browser then needs to trust only the local certificate. CORS and the content security policy for S3 are only checked in AWS.

**Signing in through Google and others, in a browser.**
The emulator does not serve Cognito's hosted sign in. `CognitoExtension.signInPage` sends the browser to a `LocalSignInPage` instead, served on the application's own origin through `LocalFunctionUrl.Configuration.route`. It names the provider as its plug in does, by `SignInProvider.getLabel()`, such as Apple, lists the test users with their roles in a drop down that is typed in to find one by name or role, the first administrator chosen to start with, and continuing returns the browser to the application's callback with a real code for that user, as Cognito would. It is the same for every provider, so it is the base's, and a provider's plug in brings no stand in of its own.

**Emails Cognito sends, such as the code to reset a password.**
Checked by trying, on 20 December 2026: the emulator sends no email, and the code is seen nowhere. It does run Cognito's custom email sender. Given `LambdaConfig` with `CustomEmailSender` and a `KMSKeyID`, by `UpdateUserPool`, and `lambda add-permission` for `cognito-idp.amazonaws.com`, without which Cognito is refused, a forgotten password calls the function with `triggerSource` `CustomEmailSender_ForgotPassword` and the code encrypted. The installed emulator, as in OfficeAssistant's image, runs a Python function itself, with no Docker. So `CognitoLocalMailbox` in `officecloud_cognito` sets up that sender when a run signs in by password, and gives each email it was given, with its code, as a `LocalMessage`. It is a `LocalStandInType`, as Cognito's sign in page is. `UpdateUserPool` sets everything it is not given back to its default, so it gives back all the pool already has. `PasswordLocalMailboxTest` in OfficeAuthentication proves a password reset by its code.

**Emails the application sends.**
The emulator's SES sends only to verified addresses, as a new AWS account does, so most emails tried locally would be refused. So `SesLocalMailbox` in `officecloud_email` stands in for SES's call to send an email, on the application's own origin, reached through `OFFICECLOUD_LOCAL_SES`, and keeps each as a `LocalMessage`.

**The messages of a local run.**
A stand in that catches messages gives them through `LocalStandInType.Started.getMessages`, each with its kind, such as `email`. `LocalMessages` puts those of every stand in together, newest first. OfficeBuild serves them at `/.local/messages/`, a page for a developer, and `/.local/messages/list.json`, which Office Assistant's Show messages button and OfficeBuild's `messages` tool read. A new way of reaching a person, such as a text message, joins the list by its stand in giving another kind. They are of the run only, in memory.

Still to check: the base image carries no licence label. If its terms matter, an image can be built from Corretto with the two Apache 2.0 parts.

**The application's own domain.**
Checked by trying, on 20 December 2026. Route 53's hosted zones work: `CreateHostedZone` gives four name servers in its delegation set, and `ChangeResourceRecordSets` keeps records. Route 53 Domains answers `CheckDomainAvailability`, with a price, `RegisterDomain` and `ListDomains`, but registering a domain makes no hosted zone, as AWS does. Certificate Manager's `RequestCertificate` gives the DNS record that checks it, yet the certificate stays `PENDING_VALIDATION` with that record added, so an `AWS::CertificateManager::Certificate` in CloudFormation waits until it runs out, and the stack rolls back. So `FrontDoor` marks the certificate and the domain's records as not run locally, as it does the distribution, and they are proven only in a real account. OfficeBuild's `Domains` finds and makes hosted zones through the emulator. A test stands in for a domain bought through Route 53 by making its hosted zone itself.

**CloudFormation fidelity is low.**
Third party tests put it at about 20 percent.
Checked since: the resource types OfficeCloud uses deploy through the emulator's CloudFormation, so tests deploy the same template. Gaps are filled by work after deployment or by stand ins, as in open question 13 in [decisions](decisions.md).

**Keeping a resource once its component is taken away.**
Checked by trying, on 1.0.1332, 21 December 2026. `DeletionPolicy` `Retain` works: a user pool left out of a later template stays, with its tags, and `ListUserPools` finds it. But taking it back into a stack does not: a change set of type `IMPORT` for `AWS::Cognito::UserPool` wants the identifier `UserPoolName`, where AWS documents `UserPoolId`, and then reports the pool not found.
So a resource kept, such as the user pool with its people, never leaves its stack. It is marked kept in its `Metadata`, and the deployer carries it forward from the template as deployed while a later template lacks it, so nothing is imported, on the emulator or on AWS. Only removing the application deletes it, with its stack.

**Permissions are not checked.**
The emulator never refuses a request signed with its own key.
A missing IAM permission only shows on real AWS.
So the scheduled real AWS tests matter, and the deployer should run a check after the first real deployment.

**Fidelity is partial.**
Third party tests put DynamoDB, S3 and SQS at roughly 60 to 70 percent of AWS's behaviour.
No official scores were found for Lambda, API Gateway, CloudFront, Cognito, SES or DSQL.
Release notes mention Cognito user pool fixes, so some Cognito emulation exists.
DSQL is not mentioned in the documentation read.

**It changes fast.**
AWS advises always using the latest release. See open question 8 in [decisions](decisions.md).

## Fallbacks

The emulator is public domain, so the last working version can always be kept.
LocalStack, moto and Floci are alternatives if needed.

## Sources

* [AWS announcement, 11 November 2026](https://aws.amazon.com/about-aws/whats-new/2026/11/aws-emulator-now-available/)
* [AWS Emulator user guide](https://docs.aws.amazon.com/emulator/latest/userguide/what-is-service.html), including the setting up, Linux, Docker, SDK, CLI reference, telemetry, fidelity and security pages
* [AWS Emulator product page and FAQ](https://aws.amazon.com/products/developer-tools/emulator/)
* [GitHub repository](https://github.com/aws/aws-emulator) and [releases](https://github.com/aws/aws-emulator/releases)
* [InfoQ: AWS Releases a Free Local Emulator of AWS Built Entirely by Agents](https://www.infoq.com/news/2026/11/aws-emulator-local-testing/)
* [InfoQ: AWS Open Sources Emulator for Local Testing of 200+ Services by Coding Agents](https://www.infoq.com/news/2026/11/aws-emulator-agents/)
