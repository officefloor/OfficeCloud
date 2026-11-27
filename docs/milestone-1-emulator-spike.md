# Milestone 1: emulator spike

## Goal

Find out how well AWS Emulator supports what OfficeCloud needs, from Java, before designing the modules in detail.
The answers decide how local testing works for every capability.

Tests live in the module they explore, starting with Cognito in `officecloud_authentication`. Code that turns out to be throwaway is removed before release.
Write the findings into the Results section below, then update [decisions](decisions.md) and the other documents they affect.

## Before starting

* Read [AWS Emulator](aws-emulator.md).
* Use `officecloud_awsemulator`. Its `AwsEmulatorExtension` builds the Docker image on first use and starts the emulator.
* Pin the version used, and record it below.
* Turn telemetry off.

## Questions to answer

| # | Question | How to test |
| --- | --- | --- |
| 1 | Can Java 17 with AWS SDK for Java 2.x call the emulator, with a trust store built by copying the JDK's and adding the emulator certificate? | Build the trust store copy in code on start. Call STS `GetCallerIdentity`, then a normal HTTPS site, from the same JVM |
| 2 | Does host prefix injection need turning off, and how? | Call a service that uses host prefixes with and without the setting |
| 3 | Parameter Store: do standard parameters and secure strings work? | Put and get both. Check a secure string is not returned in plain text without decryption |
| 4 | Is Aurora DSQL emulated? | Try to create a cluster and connect with JDBC and an IAM token. If not emulated, record it, and plan plain PostgreSQL locally |
| 5 | Cognito: do sign up, sign in and token checks work? | Create a user pool with the Essentials tier, sign up a user, sign in, and verify the token's signature with an OIDC library against the pool's keys |
| 6 | S3: put, get, delete and list? | Basic object operations |
| 7 | SES: can an email be sent, and can it be seen? | Send one, and look for an inspection endpoint or log |
| 8 | CloudFormation: can the emulator deploy a template with a bucket, a parameter and a user pool? | Deploy a small template. Compare with direct API calls. Decides open question 13 |
| 9 | Lambda: does a Java function run, and can a function URL be called? | Optional. The design does not rely on it locally |
| 10 | How long does the emulator take to start, and how much memory does it use with these services in use? | Measure |

## Done when

* Every question has an answer in Results, with the emulator version.
* [Decisions](decisions.md) is updated: open questions 3 and 13 at least.
* The design is updated where an answer changes it.

## Results

Emulator version used: 1.0.639, in Docker, built 27 November 2026.

| # | Answer | Notes |
| --- | --- | --- |
| 1 | Partly. Java 17 with SDK 2.x calls STS `GetCallerIdentity` and gets account `000000000000` | Done without a trust store copy: each client gets trust managers for `ca.pem` only, so the JVM trust store is untouched. A normal HTTPS call from the same JVM is not yet tested |
| 2 | | |
| 3 | | |
| 4 | Partly. On 1.0.639 the emulator creates DSQL clusters, reports the endpoint `127.0.0.1`, serves a PostgreSQL endpoint, and accepts SDK tokens. It cannot yet run JPA | Each cluster gets a port from `EMULATOR_LISTENER_PORT_RANGE`, not reported by the API. The endpoint is SQLite behind PostgreSQL's simple query protocol only: JDBC parameters other than strings fail, as do `::` casts, `timestamp with time zone`, catalog views and decimal scale. Reported to AWS as aws/aws-emulator#698 and #699. Local tests use PostgreSQL 16 instead |
| 5 | Mostly yes. Essentials tier pools, a client with a secret, `USER_PASSWORD_AUTH` sign in, refresh, sign out and groups work. Access tokens verify against `<issuer>/.well-known/jwks.json`. The issuer is `https://127.0.0.1:9297/<pool>` | The OAuth2 token and user info endpoints and ID token verification fail in AWS's scores, so hosted sign in pages are not usable locally yet. Sign up was not tested |
| 6 | | |
| 7 | | |
| 8 | | |
| 9 | | |
| 10 | Partly. Under 6 seconds from test start to tests done, with the image already built. The first image build took about 2 minutes | Memory not yet measured |
