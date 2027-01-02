# Build and release

## Build conventions

Follow OfficeFloor's conventions, so the projects feel like one family.

| | |
| --- | --- |
| JDK | 17. Temurin in CI. Code must compile and run on JDK 17 |
| Maven | 3.9.x. No wrapper committed in OfficeFloor |
| Indentation | Tabs, as in OfficeFloor |
| OfficeFloor dependency | 4.3.0, on Maven Central, group `net.officefloor`. Import OfficeFloor's BOM, `net.officefloor:bom` |
| Branch | `main` |
| Tests | Every feature has tests. Features are shown by the examples in each component's guide, tested in the build |

Layout, as in OfficeFloor: `bom/pom.xml` is the parent of every module and holds the versions. It imports OfficeFloor's BOM, which also brings JUnit, and the AWS SDK for Java 2.x BOM. The root `pom.xml` lists the modules. Install with `mvn -f bom/pom.xml install`. Building from the root `pom.xml` works, but does not install the bom, so a later build of one module (`-pl`) reads a stale bom from the local repository and loses dependencies. Versions use `${revision}`, resolved by the flatten plugin on install.

OfficeFloor's own build is a good reference: `~/OfficeFloor/bom/pom.xml` drives its reactor, and `~/OfficeFloor/CONTRIBUTING.md` describes it.
OfficeFloor skips some integration tests unless environment variables such as `OFFICEFLOOR_DOCKER_AVAILABLE` or `OFFICEFLOOR_AWS_AVAILABLE` are set. OfficeCloud does the same: tests marked `@UsesAwsEmulatorTest` are skipped when `OFFICECLOUD_EMULATOR_AVAILABLE` is `false`. `OFFICECLOUD_AWS_AVAILABLE` is planned for real AWS tests.

## Front end plugins

Front end plugins are in `frontend/`, built with their own tools, not Maven. The first is `frontend/vite-plugin`, the npm package `@officefloor/officecloud-vite`.

| | |
| --- | --- |
| Language | Plain JavaScript modules, with a hand written `index.d.ts`, so there is no compile step |
| Node | 20 or later |
| Dependencies | None at run time. Vite is a peer dependency, and a development dependency for the tests, pinned with `pnpm-lock.yaml` committed |
| Licence | Apache 2.0. Dependencies must be Apache 2.0 compatible, such as MIT |
| Tests | `pnpm test`, Node's own test runner, building a small front end with Vite |
| Telemetry | None. The plugin only writes a file, and never calls AWS or anything else |

Until it is published to npm, it is published only to a local registry, as `mvn install` puts a component in the local Maven repository. `./install-local.sh` in `frontend/vite-plugin` tests it, then publishes it to Verdaccio at `http://127.0.0.1:4873`, in the container `officeassistant-registry`, on the Docker network `officeassistant`, starting it when not running, so OfficeAssistant's container reaches it by name however it was started. OfficeBootstrap's local configuration starts the same registry with OfficeAssistant, so the containers reach it by name. Its `publishConfig` names the local registry, so it cannot be published to npm by accident.

Front ends name the package and version exactly as they will once published, never by a `file:` path. pnpm on this computer finds it through `~/.config/pnpm/config.yaml`:

```yaml
registries:
  "@officefloor": http://127.0.0.1:4873/
minimumReleaseAgeExclude:
  - "@officefloor/*"
```

pnpm refuses a package published in the last day, hence the second setting. The same version is published again each time, as a Maven SNAPSHOT is, and a front end takes the new one with `pnpm update @officefloor/officecloud-vite`.

CI is to run `pnpm install --frozen-lockfile` and `pnpm test` in `frontend/vite-plugin` alongside the Maven build. OfficeFloor's own packages are let through that wait, by `web/pnpm-workspace.yaml` in the template and by OfficeAssistant's image, as only we publish them, each approved with two factor authentication or by npm's trusted publishing. So the platform moves to a release as soon as npm serves it.

### Releasing the Vite plugin

`release.yml` publishes it to npm once Maven Central has the release, at the same version, from the release's tag. It uses npm's trusted publishing, so no token is stored. A version already on npm is left as it is, so the job can be run again.

npm links only a package it already has, so the first version is published by hand. In this order, as npm's documents say, read on 25 December 2026:

1. Turn on two factor authentication for the npm account, and enforce it for the organisation.
2. Run the release. Its npm job tests and packs the plugin, keeps it as the run's artifact, and warns that npm does not have it yet.
3. Download the artifact, and publish it: `npm publish officefloor-officecloud-vite-<version>.tgz --access public`.
4. Just before the next release, link the package on npmjs.com to the repository `officefloor/OfficeCloud` and the workflow `release.yml`, allowing `npm publish`, as only a staged publish is allowed otherwise. A link not used within 2 days expires, so making it sooner is wasted.
5. Once a release was published through the link, restrict the package to it, refusing tokens.

## Continuous integration

GitHub Actions, modelled on OfficeFloor's `.github/workflows/`:

| Workflow | Does |
| --- | --- |
| `ci.yml` | Build and test on push and pull request. JDK 17 on Linux, Windows and macOS. Emulator tests on Linux, where Docker is available on the runners. While the OfficeFloor version named is not on Maven Central, the latest OfficeFloor is built first, so a change needing it can be tested before it is released. `release.yml` never does this |
| `aws.yml` | Scheduled. Deploys a test stack to a real AWS test account using GitHub's OIDC sign in, runs the conformance tests, then deletes the stack |
| `release.yml` | In place. Manual, on `main`. Releases the version in development, the `revision` without `-SNAPSHOT`, or a version given for a minor or major release. Signs and deploys it to Maven Central, tags the code, then moves `revision` to the next patch's snapshot. `main` takes only a commit CI passed on, so `.github/to-main.sh` first runs CI on that commit, on a branch of its own, then puts it on `main`. Nobody pushes a release tag by hand, and merging only moves `main` forward. The same as the release job of every Office repository, see Upgrading people in OfficeBootstrap's `docs/design.md` |
| `site.yml` | Builds the Maven site and publishes it to GitHub Pages |

OfficeFloor's release uses `actions/setup-java` with `server-id: central`, the secrets `SONATYPE_USERNAME`, `SONATYPE_PASSWORD`, `GPG_PRIVATE_KEY` and `GPG_PASSPHRASE`, and runs `mvn clean deploy`.

OfficeCloud's release does the same. The `release-to-maven-central` profile in `bom/pom.xml`, switched on by `-Dofficefloor-deploy=sonatype`, adds source and javadoc jars, signs, and publishes with Sonatype's `central-publishing-maven-plugin`. The repository needs those four secrets set before the first release. The flatten plugin is in `bom/pom.xml` too, so the bom is published with its `revision` resolved, as well as every module.

## Maven Central limits

Facts from Sonatype, checked 26 November 2026.

* **Limits apply per organisation**, across all its namespaces. OfficeFloor, OfficeCloud and OfficePayment share one allowance if published under one organisation.
* **Three monthly measures:** release count, file count and release size.
* **No numbers are published.** They show in Sonatype's Usage Center. Limits are set where the top 10 percent of publishers begin. In the 90 days before publication, that was about 7 releases, 1,167 files and 78 MB a month.
* **File count includes** signatures, checksums, source jars and javadoc jars.
* **What counts as one release is not defined.** It may be each module or each upload.
* **Going over** starts a 30 day grace period. After that, releases over the limit are refused. Published artifacts are never removed.
* **Higher limits can be requested** from Sonatype support.

**Granted on 16 December 2026,** as an open source exemption, Sonatype's request 132785: `net.officefloor` may publish 7 releases, 100 MB and 4,160 files a month. Set from the namespace's past publishing. Ask Sonatype support again if releases change.

The namespace holds OfficeFloor, OfficeCloud, OfficeAuthentication, OfficeBuild and the template, so they share it. Publishing everything, step 21.1 of OfficeAssistant's `docs/lifecycle.md`, is 5 of the 7 releases, if each upload counts as one, with OfficeFloor 4.2.0 first.

So:

* Keep modules few. File count is likely the first limit reached.
* Release only when something changed, on OfficeCloud's own cycle.
* Only the MD5 and SHA1 checksums Maven Central requires are published, not SHA256 and SHA512.
* No test jars are published, not even test source jars.
* Keep modules general purpose and useful to any OfficeFloor developer.

Sources: [Maven Central publishing limits](https://central.sonatype.org/publish/maven-central-publishing-limits/), [Publisher tiers, 8 September 2026](https://central.sonatype.org/news/20260908_publisher_tiers_commercial_use/), [Reducing publishing usage](https://central.sonatype.org/publish/reducing-publishing-usage/).

## Website: cloud.officefloor.net

Its first page is `site/index.html`. Each component then has a page, named in `site/site.json`, which is the guide it carries for the AI, `description.md`, as built. So its code comes from tested examples, and what is published is what is released.

* **Built** by `docs-site` in [officefloor.github.io](https://github.com/officefloor/officefloor.github.io), which OfficeAuthentication and OfficeBuild use too, so the three sites look as one. It also writes each page as Markdown, `llms.txt` and `llms-full.txt`, for an AI, with `site/AGENTS.md`. Decided on 29 December 2026, in place of Maven site.
* **Published** to GitHub Pages by the Site workflow, `site.yml`, run by hand on `main`: before a release, and again after it, so the pages no longer say the release is on its way.
* **Named by what is released.** Each component's `<url>` is its page, and every other module's is the site. The release refuses while a page named is missing, as a version on Maven Central can never be changed.
* **Tutorials** of making, running and deploying a whole application are OfficeBuild's, at [build.officefloor.net](https://build.officefloor.net).

## Known flaws

Each release first checks what it depends on for known flaws, CVEs, with `.github/known-flaws.py`, so none goes out. It asks [OSV](https://osv.dev), telling it only the names and versions of public packages. A flaw that is high or critical, or of no known severity, stops the release. A lesser one is only shown.

* **Fix it by raising the version,** in `bom/pom.xml` here when OfficeFloor or the AWS SDK brings it. Every application takes its versions from this BOM, through the platform, so one change reaches OfficeAuthentication, OfficeBuild and the template. Remove the version once what brings it names as new a one.
* **Accept one only when it can not harm an application,** in `.github/known-flaws.txt`, its identifier then why.
* **`officecloud_cognito` leaves out `io.jsonwebtoken`,** which `officejwt` brings. It reads tokens, which signing in here never does, and it has a known flaw with no fix.

The same script is in OfficeAuthentication, OfficeTemplate and OfficeBuild. OfficeBuild's release also checks an application made from the template, as people get.
