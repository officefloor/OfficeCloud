# AWS services

Every default must fit inside AWS Always Free allowances.
All figures here must be checked against current AWS terms before release. They change.

## The AWS free tier since July 2025

* New AWS accounts choose a Free plan or a Paid plan.
* The Free plan closes the account after 6 months or when its credits run out. It cannot host a lasting application.
* Production is never on the Free plan. See the Decided table in [decisions](decisions.md).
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

## Example monthly costs

An example of how little an application costs in a Paid plan account, much less than a typical SaaS stack. These are estimates from public prices in US East, checked in November 2026, not measurements.

**Assumed.** Each active user makes about 1,000 API requests a month. Each request runs about 100 ms on Lambda at 512 MB on `arm64`, and makes about 2 DynamoDB reads and sometimes a write. Front end files add about half again to CloudFront's requests. Cold starts and DSQL are left out.

| | Hobby | Small business | Growing | Busy |
| --- | --- | --- | --- | --- |
| Users signing in a month | 100 | 1,000 | 10,000 | 100,000 |
| API requests a month | 100 thousand | 1 million | 10 million | 100 million |
| CloudFront requests a month | 200 thousand | 2 million | 15 million | 150 million |
| Lambda | $0 | $0 | about $3 | about $80 |
| CloudFront with WAF | $0, Free plan | $9 to $15 | about $17 | about $200 |
| Cognito Essentials | $0 | $0 | $0 | about $1,350 |
| DynamoDB | $0 | $0 | $0 to $4 | $5 to $40 |
| Lambda logs | $0 | $0 | $0 | about $10 |
| S3 files and SES email | under $1 | under $1 | $1 to $3 | $5 to $10 |
| **Total** | **about $0, or $2 with a domain** | **about $10 to $15** | **about $20 to $25** | **about $1,650** |
| Per active user | about 2 cents with a domain | about 1.5 cents | about 0.25 cents | about 1.7 cents |

A custom domain adds $0.50 a month for a Route 53 hosted zone, plus about $15 a year for a `.com`.

**Where the money goes.**

* **Cognito.** The first 10,000 users signing in each month are free. Then Essentials is $0.015 a user, more than everything else together at 100,000 users. Lite is $0.0055 a user, but has fewer features.
* **CloudFront.** Flat rate plans never charge overage: Free is $0 for 1 million requests and 100 GB, Pro is $15 for 10 million and 50 TB, Business is $200 for 125 million. Each includes WAF. On pay as you go, CloudFront is free up to 10 million requests and 1 TB, then about $0.01 per 10,000 requests, and WAF costs $5 a month, $1 a rule and $0.60 per million requests. Pay as you go is cheaper between about 1 and 15 million requests. The flat plans cannot surprise anyone with a bill.
* **Lambda.** Free up to about 8 million requests a month at these settings, then about $8 per extra million.
* **DynamoDB.** Free on provisioned capacity until reads stay above about 25 a second.
* **Logs.** OfficeCloud logs nothing per request, apart from a line for each usage event a front end sends to `/api/alive`, a few hundred bytes each. Lambda writes its own lines for each call. A system log level of `WARN` removes most of them.
* **DSQL.** 100,000 DPUs and 1 GB free, then about $8 per million DPUs and $0.33 per GB. Use per request depends on the queries, so it must be measured on AWS.

**Against revenue.** Users who do not sign in that month cost almost nothing, only their stored data. Above 10,000 active users, each costs about 1.8 cents a month: 1.5 cents for Cognito Essentials and 0.35 cents for their requests. At $5 a month per active user, AWS is about 0.05% to 0.4% of revenue. Card fees cost far more: Stripe's standard US fee of 2.9% plus 30 cents is about 9% of a $5 monthly payment. Users who never pay are the one way AWS cost could matter: 100,000 of them cost about $1,650 a month, or about $800 on Cognito Lite.

Sources: [CloudFront flat rate pricing plans](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/flat-rate-pricing-plan.html), [Amazon CloudFront pricing](https://aws.amazon.com/cloudfront/pricing/), [AWS Lambda pricing](https://aws.amazon.com/lambda/pricing/), [Amazon Cognito pricing](https://aws.amazon.com/cognito/pricing/), [Amazon DynamoDB on demand pricing](https://aws.amazon.com/dynamodb/pricing/on-demand), [AWS WAF pricing](https://aws.amazon.com/waf/pricing), [Aurora DSQL pricing](https://aws.amazon.com/rds/aurora/dsql/pricing/), [Stripe pricing](https://stripe.com/pricing).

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
* **One allowance per organisation.** Once UAT is added, it shares the 10,000 with production. Report the combined count.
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
