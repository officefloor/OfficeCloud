# Decisions

Record every decision here as it is made, then update the other documents it affects.

## Decided

| Decision | Outcome |
| --- | --- |
| Purpose | An OfficeFloor feature that makes OfficeFloor easier to adopt. General purpose, usable by any OfficeFloor developer on its own |
| Licence | Apache 2.0 |
| Licences of dependencies | Must be compatible with Apache 2.0. This includes any emulator bundled with a module |
| Repository | github.com/officefloor/OfficeCloud, public |
| Website | cloud.officefloor.net, built and published the same way as officefloor.net, with documentation and tutorials |
| Build order across projects | OfficeCloud first, then OfficePayment, then OfficeBuilder |
| First cloud | AWS. Azure possibly later |
| One cloud per application | An application is tied to AWS or Azure. Moving later depends on whether its data stores can migrate |
| Framework | OfficeFloor alone. No Spring |
| AWS SDK | AWS SDK for Java 2.x only |
| Local testing | Against AWS Emulator, released by AWS on 11 November 2026 under CC0. No AWS account needed while building |
| Configuration | Systems Manager Parameter Store, standard parameters |
| Secrets | Parameter Store secure strings, encrypted with an AWS managed key. Not Secrets Manager |
| Database | Aurora DSQL, through JDBC |
| Sign in | Cognito, Essentials tier, through OpenID Connect. Never the Plus tier |
| File storage | S3 |
| Email | SES |
| Hosting on AWS | Lambda. Locally, the same application runs as a plain Java web server |
| Lambda server | OfficeCloud's own Lambda HTTP server. OfficeFloor's `officeserver_sam` is not used |
| Deployment | CloudFormation. Each module produces its own part of the template from its configuration. OfficeCloud assembles one template and deploys it through a change set |
| Deployment tooling | From Java, through AWS SDK for Java 2.x. No SAM, CDK or AWS command line |
| Environments | Local, UAT and production. The same build in each. Only configuration differs |
| AWS accounts | An AWS Organization with a management account for billing only, a UAT account and a production account. OfficeBuilder sets this up. OfficeCloud deploys into an account it is given |
| Where secrets live | On the developer's machine, in a single file in their home directory, readable only by them. Run time secrets are copied to the cloud secret store at deployment. Never in code or repositories |
| Team working | No shared secrets. Each person authenticates individually |
| Security guarantee | None is given. OfficeCloud follows industry best practice and says so plainly |
| Build layout | As OfficeFloor: `bom/pom.xml` is the parent. It holds versions, imports OfficeFloor's BOM and the AWS SDK for Java 2.x BOM, and drives the reactor. The root `pom.xml` lists the modules. Builds from either |
| Sign in module | `officecloud_login`, its own module. Cognito sign in, and the user's security permissions injected into OfficeFloor functions. Simpler than Spring Security |
| Where emulator tests live | In the module they test, starting with Cognito in `officecloud_login`. Not a separate `spike` directory |
| Secrets module | `officecloud_secrets`, its own module. Application code gets a `Secrets` managed object from `SecretsManagedObjectSource`, and reads each value as a `Secret` that never prints its value. Values come from Parameter Store secure strings. `SecretsExtension` loads secrets into AWS Emulator for tests |
| Module per capability | Secrets, database (through JPA) and sign in each get their own module, built in that order. Sign in reads its Cognito details through secrets |
| Emulator test support | `officecloud_awsemulator`, its own module. Builds the AWS Emulator Docker image with OfficeFloor's `officedocker_test`, and provides JUnit 5 extensions: `AwsEmulatorExtension` starts it in Docker, `AwsEmulatorConnectExtension` connects to one already running. Tests marked `@UsesAwsEmulatorTest` are skipped when `OFFICECLOUD_EMULATOR_AVAILABLE` is `false` |

## Open questions

Each has a suggested default so work can continue.

1. **Maven namespace.** `net.officefloor.cloud`, or `net.officefloor` with `officecloud_` artifact names? Suggested default: `net.officefloor.cloud`. The build uses it for now, at version `1.0.0-SNAPSHOT`.
2. **Module granularity.** Decided for secrets, database and sign in: one module each. Still open for configuration, file storage and email. Suggested default: one module each, to match. Maven Central file count limits favour fewer modules, so test support stays inside each module rather than in separate `_test` modules.
3. **Is DSQL emulated?** If not, local runs use plain PostgreSQL, and a check must keep SQL inside DSQL's supported subset. Answered by milestone 1.
4. **Database migrations.** Does Flyway, through OfficeFloor's `officeflyway`, work within DSQL's limits on schema changes?
5. **Cognito sign in screens.** Cognito's hosted pages, or TanStack components? If components, here or in a separate front end package? Suggested default: hosted pages first.
6. **Free allowances across accounts.** Are Lambda and DSQL allowances per account, or shared across an AWS Organization? Cognito's is shared. Check AWS's own pages.
7. **Lambda cold start.** Is SnapStart enough for OfficeFloor on Java? Measured in milestone 7.
8. **Emulator version.** Which version to pin. It releases several times a day. AWS advises always using the latest, as security fixes only ship there. `officecloud_awsemulator` builds its image from the latest release on first use, then keeps it until the image is removed, so in practice the version moves when a developer chooses. First built: 1.0.639. Suggested default: keep this, and in CI rebuild the image on each run so tests always see the latest.
9. **Lambda front door.** Function URL or API Gateway? Suggested default: function URL. It is free and simple.
10. **Lambda event format.** Write the few event types needed, or depend on `aws-lambda-java-events`? Suggested default: write them, to keep the jar small.
11. **Template format.** JSON or YAML? Suggested default: YAML, as it is easier to read.
12. **DSQL in CloudFormation.** Does `AWS::DSQL::Cluster` support every setting needed?
13. **Local resource creation.** Can the emulator deploy the CloudFormation template, or must local resources be created by direct API calls? Suggested default: direct API calls, as third party tests put the emulator's CloudFormation fidelity at about 20 percent. Answered by milestone 1.
14. **SES locally and in UAT.** SES starts in a sandbox that only sends to verified addresses. How does UAT handle that? Suggested default: verify test addresses in UAT.
15. **Function URL authentication.** Public function URL with OfficeFloor handling sign in, or IAM authentication with a front door? Suggested default: public URL, with OfficeCloud's sign in checking tokens.
16. **Front end hosting.** S3 with CloudFront for the TanStack front end belongs to which project? Suggested default: OfficeCloud provides a storage and hosting contribution, so the template is complete.
17. **Secret names in Parameter Store.** Suggested default: `<path><name>`, with the path set by the `path` property and defaulting to `/officecloud/`. Each application should set its own path, so least access can grant read on that path only.
18. **Secret caching.** Suggested default: each secret is read once and held for the life of the application. A rotated secret is picked up on restart. Fewest calls, and fastest after the first read.
