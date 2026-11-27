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
| Cognito | Pools, clients with secrets, password sign in, refresh, sign out and groups work. Tokens are signed and the JWKS is served at `<issuer>/.well-known/jwks.json`, with the issuer on the emulator's own address. OAuth2 endpoints for hosted pages do not work yet |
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

## Limits that shape the design

**Data is lost on every restart.**
Tables, buckets, parameters and sample data must be recreated on every start.
Each module's local setup should create its resources and seed sample data.

**Lambda execution is not documented.**
Nothing read says which runtimes run, whether Java runs, or whether a function URL call runs the function.
Release notes mention function URLs and microVMs. MicroVMs may not work inside Docker on Windows and macOS.
So locally, the application runs as a plain Java web server. It calls the emulator only for services.

**CloudFormation fidelity is low.**
Third party tests put it at about 20 percent.
So locally, resources are created by direct API calls from each module's contribution. The template is deployed only to real AWS.
Milestone 1 should recheck this.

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
