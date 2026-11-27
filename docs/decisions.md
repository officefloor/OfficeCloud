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
| Database | Aurora DSQL, through JDBC and JPA (Hibernate, through OfficeFloor's `HibernateJpaManagedObjectSource`) |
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
| Sign in module | `officecloud_authentication` (renamed from `officecloud_login`), its own module, package `net.officefloor.cloud.authentication`. Cognito sign in, and the user's security permissions injected into OfficeFloor functions. Simpler than Spring Security |
| Where emulator tests live | In the module they test, starting with Cognito in `officecloud_authentication`. Not a separate `spike` directory |
| Secrets module | `officecloud_secrets`, its own module. Application code gets a `Secrets` managed object from `SecretsManagedObjectSource`, and reads each value as a `Secret` that never prints its value. Values come from Parameter Store secure strings. `SecretsExtension` loads secrets into AWS Emulator for tests |
| Database module | `officecloud_database`. `DatabaseDataSourceManagedObjectSource` provides a pooled `DataSource` that signs each connection in with a DSQL IAM token made by the AWS SDK. No database password exists. JPA takes the `DataSource` with `persistence.dependency=datasource` |
| One database connection path | The same code in every environment: the AWS SDK makes the token, JDBC connects to the configured endpoint and port. Only configuration differs |
| Local database, for now | PostgreSQL 16 in Docker, started by `LocalDatabaseExtension`, reachable from this machine only and accepting any token. AWS Emulator's DSQL cannot yet run JPA's SQL (aws/aws-emulator#698, #699). `EmulatorDsqlJpaTest` fails once it can, which is the signal to switch the local endpoint to the emulator |
| Emulator resource endpoints | `officecloud_awsemulator` sets `EMULATOR_LISTENER_PORT_RANGE` and publishes the range on 127.0.0.1, 10 ports after the emulator's port by default. Resources such as DSQL clusters take ports from it in creation order |
| App client secret | Held only on the server. The OfficeFloor application is a confidential Cognito client and makes every Cognito call itself, with the secret from `Secrets`. PKCE alone, the public client approach, is not used |
| Standard sign in endpoints | `officecloud_authentication` provides them through `CognitoHttpSecurity.addLoginEndpoints(basePath, ...)`, so every front end uses the same calls: `POST login`, `POST refresh`, `POST logout`, `GET me`, all JSON |
| Module per capability | Secrets, database (through JPA) and sign in each get their own module, built in that order. Sign in reads its Cognito details through secrets |
| Emulator test support | `officecloud_awsemulator`, its own module. Builds the AWS Emulator Docker image with OfficeFloor's `officedocker_test`, and provides JUnit 5 extensions: `AwsEmulatorExtension` starts it in Docker, `AwsEmulatorConnectExtension` connects to one already running. Tests marked `@UsesAwsEmulatorTest` are skipped when `OFFICECLOUD_EMULATOR_AVAILABLE` is `false` |

## Open questions

Each has a suggested default so work can continue.

1. **Maven namespace.** `net.officefloor.cloud`, or `net.officefloor` with `officecloud_` artifact names? Suggested default: `net.officefloor.cloud`. The build uses it for now, at version `1.0.0-SNAPSHOT`.
2. **Module granularity.** Decided for secrets, database and sign in: one module each. Still open for configuration, file storage and email. Suggested default: one module each, to match. Maven Central file count limits favour fewer modules, so test support stays inside each module rather than in separate `_test` modules.
3. **Is DSQL emulated?** Answered: partly. Clusters, endpoints and SDK tokens work. The SQL engine does not yet run JPA. See milestone 1, question 4. Still open: a check that keeps SQL inside DSQL's supported subset, since local PostgreSQL accepts more than DSQL. Suggested default: run `DatabaseJpaTest` against a real DSQL cluster in the scheduled AWS runs.
4. **Database migrations.** Does Flyway, through OfficeFloor's `officeflyway`, work within DSQL's limits on schema changes?
5. **Cognito sign in screens.** Cognito's hosted pages, or the application's own screens? AWS Emulator 1.0.639 and 1.0.665 do not serve the OAuth2 token and user info endpoints the hosted pages rely on, so they cannot be tested locally. Suggested default changed: the application's own screens calling the standard sign in endpoints, which works locally. Add hosted pages once the emulator supports them. When hosted pages are added, the server runs the authorization code flow itself: `<base>/authorize` redirects to Cognito, and `<base>/callback` exchanges the code using the client secret, then starts a session as in question 22. PKCE is added as well, as RFC 9700 recommends it for confidential clients too. Front end side, TanStack has no sign in library of its own and none is needed: a TanStack Query `me` query and a TanStack Router `beforeLoad` guard are enough, as the browser holds no tokens.
6. **Free allowances across accounts.** Are Lambda and DSQL allowances per account, or shared across an AWS Organization? Cognito's is shared. Check AWS's own pages.
7. **Lambda cold start.** Is SnapStart enough for OfficeFloor on Java? Measured in milestone 7.
8. **Emulator version.** Which version to pin. It releases several times a day. AWS advises always using the latest, as security fixes only ship there. `officecloud_awsemulator` builds its image from the latest release on first use, then keeps it until the image is removed, so in practice the version moves when a developer chooses. First built: 1.0.639. Upgraded to 1.0.665 on 28 November 2026 by rebuilding the image with `docker build --pull --no-cache`. Suggested default: keep this, and in CI rebuild the image on each run so tests always see the latest.
9. **Lambda front door.** Function URL or API Gateway? Suggested default: function URL. It is free and simple.
10. **Lambda event format.** Write the few event types needed, or depend on `aws-lambda-java-events`? Suggested default: write them, to keep the jar small.
11. **Template format.** JSON or YAML? Suggested default: YAML, as it is easier to read.
12. **DSQL in CloudFormation.** Does `AWS::DSQL::Cluster` support every setting needed?
13. **Local resource creation.** Can the emulator deploy the CloudFormation template, or must local resources be created by direct API calls? Suggested default: direct API calls, as third party tests put the emulator's CloudFormation fidelity at about 20 percent. Answered by milestone 1.
14. **SES locally and in UAT.** SES starts in a sandbox that only sends to verified addresses. How does UAT handle that? Suggested default: verify test addresses in UAT.
15. **Function URL authentication.** Public function URL with OfficeFloor handling sign in, or IAM authentication with a front door? Suggested default: public URL, with OfficeCloud's sign in checking tokens.
16. **Front end hosting.** S3 with CloudFront for the TanStack front end belongs to which project? Suggested default: OfficeCloud provides a storage and hosting contribution, so the template is complete. Suggested default: the front end and the API share one origin. CloudFront serves the front end from S3 and routes `/auth/*` and `/api/*` to the Lambda function URL. Locally, Vite's dev server proxies the same paths to the OfficeFloor server. This is needed because the refresh cookie is `SameSite=Strict` and limited to the sign in path. Separate origins would need CORS with credentials and a weaker cookie.
17. **Secret names in Parameter Store.** Suggested default: `<path><name>`, with the path set by the `path` property and defaulting to `/officecloud/`. Each application should set its own path, so least access can grant read on that path only.
18. **Secret caching.** Suggested default: each secret is read once and held for the life of the application. A rotated secret is picked up on restart. Fewest calls, and fastest after the first read.
19. **Hibernate on real DSQL.** Hibernate's standard PostgreSQL dialect is used. Not yet tried against a real DSQL cluster, which lacks some PostgreSQL features. Suggested default: UUID identifiers, no sequences, and schema created by migrations rather than Hibernate. Check in the first real AWS run.
20. **OfficeFloor JWKS parsing.** OfficeFloor 4.0.2 reads JWKS RSA `n` and `e` as signed numbers (`JwksKeyParserContext.getBase64BigInteger` uses `new BigInteger(bytes)`). Standard keys, such as Cognito's, are dropped. `CognitoLogin.retrieveJwks` works around it. Fixed in OfficeFloor on branch `OfficeCloud_enhancements` (commit `065bae5628`), where all OfficeFloor changes for OfficeCloud are collected. Once released, remove the workaround.
21. **Sign in design.** Suggested default, built and tested in `officecloud_authentication`: `CognitoLogin` signs in with user name and password through the AWS SDK (`USER_PASSWORD_AUTH`), refreshes and signs out, with the app client secret from `Secrets`. Requests carry the access token as a bearer token, checked by OfficeFloor's `JwtHttpSecuritySource` against `<issuer>/.well-known/jwks.json`. Only access tokens for the configured issuer and app client are accepted. Cognito groups are the roles for `@HttpAccess`, and `CognitoClaims` is injected as the current user. On AWS the issuer is derived from the pool id. Locally only the `issuer` setting changes.
22. **Where the front end keeps tokens.** Suggested default, agreed in direction but not yet built: nowhere. The server keeps them, following the backend for frontend pattern. On sign in the server stores the access, id and refresh tokens in a session and sets one cookie, `officecloud_session`, holding only a long random session id. The cookie is `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/`, so page scripts cannot read it. The front end knows it is signed in when `GET <base>/me` returns `200`. Each request's security looks up the session, refreshes the tokens with the client secret when the access token has expired, and checks the access token with OfficeFloor's JWT security as now. Sign out deletes the session, so the cookie stops working at once, and signs out of Cognito. Requests that change data also have their `Origin` header checked against cross site request forgery. Needs: a way for OfficeFloor's JWT security to take the token from the session rather than the `Authorization` header, either an OfficeFloor change on `OfficeCloud_enhancements` or OfficeCloud's own security source. This replaces the earlier default, as built, where the access token went to the front end in the JSON body and the refresh token in a cookie.
23. **Sign in endpoint details.** Suggested defaults, as built: base path chosen by the application (`/auth` in tests), refresh cookie lasting 30 days to match Cognito's default refresh token life, `Cache-Control: no-store` on every response, and errors as `{"error": "..."}` with a message safe to show the user. Sign out signs the user out of every session, not just this one.
24. **Where sessions are stored.** Suggested default: a DynamoDB table, key `sessionId` (string), holding the tokens, the user and an `expiresAt` time. Provisioned capacity of 5 reads and 5 writes, inside the Always Free allowance of 25 of each and 25 GB, which covers provisioned tables only, not on demand. Sessions are written with `attribute_not_exists(sessionId)`, so an id is never reused. Time to live on `expiresAt` cleans up the table, but AWS deletes expired items only within a few days, so every read checks `expiresAt` itself. IAM access is `GetItem`, `PutItem` and `DeleteItem` on that one table. Why not RDS: it runs and charges all day once its first year credits end, and from Lambda needs a VPC. Why not DSQL: every request would use DSQL capacity and a pooled connection, expired sessions would need a cleanup job, and sign in would force a database on applications that have none. Checked on AWS Emulator 1.0.665: `CreateTable` with provisioned capacity, conditional `PutItem`, `GetItem` including a missing item, `DeleteItem`, `UpdateTimeToLive`, and expired items staying readable until swept all pass the emulator's own tests.
