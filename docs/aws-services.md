# AWS services

Every default must fit inside AWS Always Free allowances.
All figures here must be checked against current AWS terms before release. They change.

## The AWS free tier since July 2025

* New AWS accounts choose a Free plan or a Paid plan.
* The Free plan closes the account after 6 months or when its credits run out. It cannot host a lasting application.
* Joining an AWS Organization upgrades an account to the Paid plan, permanently. The design uses an organisation, so accounts are on the Paid plan.
* Always Free allowances still apply on the Paid plan. Zero cost rests on these alone.
* The Paid plan can bill. Budget alerts and warnings before an allowance is passed are required. A surprise bill would break the core promise.
* Standalone accounts created only to gain more free allowance may breach AWS's terms. The design must not depend on it.

## Services and allowances

| Need | Service | Free allowance, as far as known | Notes |
| --- | --- | --- | --- |
| Configuration | Parameter Store, standard parameters | Believed free | Advanced parameters cost. Use standard |
| Secrets | Parameter Store secure strings, AWS managed key | Believed free | Secrets Manager charges per secret per month. Avoid |
| Database | Aurora DSQL | 100,000 DPUs and 1 GB storage a month, on both plans | $8 per million DPUs and $0.33 per GB month in US East above that. No DPU charge when idle |
| Sign in | Cognito, Lite or Essentials | 10,000 monthly active users a month | Per account or organisation, not per user pool. Plus tier has no allowance |
| Sign in sessions | DynamoDB, provisioned capacity, Standard table class | 25 GB, 25 read and 25 write capacity units a month | On demand tables get no free requests. Use provisioned capacity, 5 and 5 by default, with no auto scaling |
| File storage | S3, optional | None lasting: 5 GB was for an account's first 12 months only. $0.023 per GB a month, plus a fraction of a cent per thousand requests | Private bucket, TLS only, encrypted with S3's own keys. Large files go directly between browser and S3. See open question 35 in [decisions](decisions.md) |
| Email | SES, optional | None lasting. $0.10 per 1,000 emails, or $0.16 on the Essentials plan new accounts start on, plus $0.12 per GB of attachments | Starts in a sandbox: 200 a day, only to verified addresses. Leaving it needs a request reviewed by AWS Support. Cognito's own email is free, up to 50 a day. See open question 34 in [decisions](decisions.md) |
| Running code | Lambda | Standing monthly allowance of requests and compute | Java cold starts need testing, with SnapStart |
| Web requests | Lambda function URL | No separate charge known | API Gateway has its own allowance |
| Front end | S3 with CloudFront, Free flat rate plan | 1 million requests and 100 GB a month, with no charge above that. Includes AWS WAF with 5 rules | Suggested default. 3 Free plans per account. Not for AWS Free Tier plan accounts. See open question 27 in [decisions](decisions.md) |
| Deployment | CloudFormation | Free for AWS resource types | |

Whether Lambda, DSQL and other Always Free allowances are counted per account or shared across an organisation is still to be checked. Cognito's is shared across the organisation.

## Aurora DSQL

**Why.**

* A lasting free allowance. RDS only has time limited credits.
* Costs nothing when idle. Compute scales to zero.
* SQL. AI writes it well, and technical people understand it.
* Believed to need no VPC or connection pooling, using IAM authentication tokens. Confirm this.

**Design rules.**

* **PostgreSQL compatible, not identical.** DSQL lacks some PostgreSQL features. Take the exact list from AWS's current documentation. Keep SQL inside the supported subset.
* **Local testing.** If AWS Emulator does not support DSQL, run plain PostgreSQL locally. PostgreSQL accepts SQL that DSQL rejects, so a check is needed.
* **Measure usage.** How far 100,000 DPUs goes depends on the queries. Report DPU use against the allowance.
* **Azure later.** Keep to standard SQL to ease any later move.

Sources: [Aurora DSQL pricing](https://aws.amazon.com/rds/aurora/dsql/pricing/), [AWS Free Tier databases](https://aws.amazon.com/free/database/).

## Cognito

| Tier | Free each month | Price above that |
| --- | --- | --- |
| Lite | 10,000 monthly active users | Per user, see AWS pricing |
| Essentials | 10,000 monthly active users | $0.015 per user |
| Plus | None | $0.020 per user from the first |
| Sign in through SAML or OIDC federation | 50 monthly active users, any tier | Per user |

The allowance does not expire. Machine to machine tokens are not covered.

**Design rules.**

* **Never use Plus.** Set the tier to Essentials explicitly in the template.
* **Recover accounts by email only.** Text messages cost money through SNS. See open question 28 in [decisions](decisions.md).
* **Prefer direct sign in and social sign in.** Google, Facebook, Apple and Amazon count in the 10,000 free users. Other providers, such as LinkedIn, are OpenID Connect federation, free for only 50 users. See open question 29 in [decisions](decisions.md).
* **One allowance per organisation.** UAT and production share the 10,000. Report the combined count.
* **Wrap behind a generic "current user" interface**, using OpenID Connect and a maintained OIDC library such as Nimbus. Application code never calls Cognito directly.
* **Users cannot move between identity services** without a password reset. This matters for any later move to Azure.

Sources: [Amazon Cognito pricing](https://aws.amazon.com/cognito/pricing/), [AWS Builder Center: sign in for 10,000 users at $0](https://builder.aws.com/content/3KlTXfJhkIuYFkyPkM2P16amtXC/sign-in-for-10000-users-at-dollar0-with-amazon-cognito).

## Lambda

* The application runs on Lambda in AWS, and as a plain Java web server locally, with no code change.
* OfficeCloud provides its own Lambda HTTP server, in `officecloud_lambda`. It takes the function URL event, hands the request to OfficeFloor's HTTP handling, and returns the response.
* OfficeFloor's `officeserver_sam` is not used.
* Java cold starts can be slow. Test Lambda SnapStart with OfficeFloor.

## CloudFormation

* Each module contributes its resources and permissions from its configuration. See [design](design.md#deployment-with-cloudformation).
* CloudFormation cannot create Parameter Store secure strings. Secrets are written through the API at deployment.
* The application jar must be in S3 before the stack can use it. A bootstrap stack creates a deployment bucket once per account.
* Deploy through change sets, so changes are shown before they run, and failures roll back.

## Vendor libraries over Spring libraries

Spring maintained cloud libraries exist but are not used. They bring in Spring's start time and model.

| Library | Why not |
| --- | --- |
| Spring Cloud AWS | Brings in Spring. No cross cloud abstraction |
| Spring Cloud Azure | Brings in Spring. Azure only |
| Spring Cloud Function | Brings in Spring. OfficeFloor already plays this role |

Use what vendors maintain themselves, and keep the OfficeFloor layer thin:

| Need | Library or standard |
| --- | --- |
| AWS services | AWS SDK for Java 2.x |
| Sign in | OpenID Connect, with a maintained Java OIDC library such as Nimbus |
| Database | JDBC and the PostgreSQL driver, with IAM token sign in for DSQL |

Check each library is current and maintained before depending on it.
