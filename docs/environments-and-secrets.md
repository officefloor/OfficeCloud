# Environments and secrets

## Environments

An application starts with two environments: local and production. Most people starting out build alone, and test their changes locally against AWS Emulator. UAT comes later, for teams who need to test their changes together before production. It is not built for the first release. The same build moves from one environment to the next. Only configuration changes.

| | Local | UAT, later | Production |
| --- | --- | --- | --- |
| Purpose | Build and try | Test changes from several people together before launch | Live |
| Where | Developer's laptop | An AWS account | A separate AWS account |
| Cloud services | AWS Emulator | Real AWS | Real AWS |
| Vendor services | Emulators | Test accounts and sandboxes | Live accounts |
| Data | Sample data, recreated on each start | Test data | Real data |
| Keys | Generated locally | Test keys | Live keys |

**Moving between environments.**

1. Local to production: the developer chooses to go live. Live keys are supplied, and the same build is deployed.
2. Later, with UAT: local to UAT, then UAT to production once UAT is signed off.

## AWS accounts

AWS best practice is a separate account per environment. The account is AWS's strongest isolation boundary.
A mistake, leaked key or runaway cost in UAT cannot touch production.

OfficeCloud creates an AWS Organization with a management account and a production account, from the person's own first sign in to AWS. A UAT account is added later, when a team needs one:

| Account | Holds |
| --- | --- |
| Management | Billing only. No workloads, as AWS advises |
| Production | The live application, its data and its source code |
| UAT, later | The test environment, using vendor test accounts. In the organisation, so a Paid plan account with its own CloudFront Free plan and WAF, matching production |

Accounts created inside an organisation need no extra sign up or card. One bill.
Production is never on AWS's Free plan, which closes the account after 6 months. It is a Paid plan account, so its resources are kept.
OfficeBuild's setup step creates the accounts, so this never depends on OfficeAssistant. It can also deploy into an account it is given. How the setup step works is open question 45 in [decisions](decisions.md).

## Where secrets live

* The developer's secrets stay on their own machine, in a single file in their home directory, readable only by them. This is the same approach as the AWS command line's credentials file.
* Secrets never go into code, repositories, templates or logs.
* A deployed application still needs some secrets at run time, such as a live payment key.
* At deployment, only those are copied from the local file into Parameter Store secure strings in that environment's account.
* The running application reads them through OfficeCloud's secrets interface.
* Permission to deploy does not include permission to read the application's secrets.

**The secrets interface must:**

* Never return secrets to logs, error messages or `toString` output.
* Hold a secret in a dedicated type that does not print its value.
* Keep secrets out of reach of anyone with read only access.

**Points to check.**

* A container reading the file from the home directory must not loosen its permissions.
* Windows file permissions differ from macOS and Linux. Restricting the file to one user must be tested there.
* If the machine is lost, the file is lost. Vendor keys can be issued again and the old ones revoked.

## Credentials for AWS

* OfficeCloud uses the standard AWS credential chain. It never stores credentials.
* Locally, it uses the emulator's generated keys, under `~/.aws/emulator/<port>/`.
* In CI, real AWS runs use GitHub's OIDC sign in to AWS for short lived credentials. Never stored keys.

## Team working

No shared secrets. Each person signs in individually, to AWS and to any vendor, with their own identity.
