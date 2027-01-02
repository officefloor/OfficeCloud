# Module contract

Every OfficeCloud capability, and every module contributed later by others, must meet all of these.
The same rules will apply to OfficePayment and to vendor contributed building blocks.
They keep the promise that applications wire in tested code that runs locally, costs nothing while small, and deploys from configuration.

## 1. Generic interface

* Application code depends on a generic interface, never on a cloud SDK.
* The interface is provided to OfficeFloor functions as a managed object.

## 2. Local emulator

The capability must run fully on a laptop, with no internet and no account.

* Use AWS Emulator for AWS services. For a vendor with no emulator, the module provides its own and maintains it.
* It must be free to use and to bundle, under a licence compatible with Apache 2.0.
* It must start quickly, from a known state, with sample data.
* It must cover every operation the module uses.

## 3. Conformance tests

* One test suite for the module's interface.
* It must pass against the emulator, and against a real AWS account or vendor sandbox.
* Passing both is the evidence that local testing can be trusted.
* It runs on every release, and on a schedule against real AWS, to catch a service changing without notice.

## 4. Configuration and secrets through OfficeCloud

* All settings go through OfficeCloud's configuration interface.
* All keys and passwords go through OfficeCloud's secrets interface.
* The module declares every setting it needs, with a plain words description.

## 5. Infrastructure from configuration

* While OfficeFloor compiles the application, the module's managed object source adds what its configuration needs to the CloudFormation model: resources, the least IAM statements, the settings the running application needs, and outputs.
* Compiling must have no side effects. `loadMetaData` never calls AWS, reads a secret or starts anything, so a deployment and a test can compile the application safely.
* The module names logical resources in its configuration, and reads their physical ids as settings when running.
* What CloudFormation cannot create is listed in the model as steps, such as writing a secure string.
* The module describes CloudWatch alarms on its own resources, for anything the owner should know about, such as a free allowance being neared. Each alarm has an id, which OfficeAssistant explains to the owner in plain words. See Alerts for the owner in OfficeAssistant's `docs/lifecycle.md`.
* The same model creates the resources in AWS Emulator for tests, so the infrastructure is tested with the code. Test only additions are marked as such. A resource type the emulator's CloudFormation does not yet support gets an emulator stand in that creates it through the API, leaving the template itself unchanged.
* See [design](design.md#deployment-with-cloudformation).

## 6. Least access

* The module declares the IAM permissions it needs, as policy statements in its part of the CloudFormation model.
* It must not ask for more than it uses. Wildcard actions and resources need a written reason.

## 7. Every environment

The module works in local and production, and UAT when added later, without code changes. Only configuration differs.
See [environments and secrets](environments-and-secrets.md).

## 8. AWS services used

* The module names the AWS services it uses, generated from its part of the CloudFormation model.
* It never states costs. AWS changes its prices, and a released module cannot change. Knowing the services, the AI looks up their current prices when the owner needs to know.
* The applications are for small businesses, with few users and light loads, so defaults stay inside AWS's free allowances. A module that cannot must be clearly labelled as optional.
* Unusual use, such as large files uploaded often, can still cost money. The module's alarms warn the owner, and `officecloud_watch` offers a way to get help. See item 5.

## 9. Security

* Dependency scan with no known serious vulnerabilities.
* Licence check of every dependency. Every licence must be compatible with Apache 2.0.
* A software bill of materials.
* Signed release artifacts.
* No telemetry without consent.

## 10. Description for AI

OfficeAssistant's AI coding model wires modules in. Each module provides:

* What it does, in plain words.
* The AWS services it uses. See item 8.
* How to configure it and connect to it.
* Worked examples.
* Any rules the generator must follow, such as "use the common interface unless the feature needs this vendor specific call".
* The rules every generated application follows are in [rules for generated applications](#13-rules-for-generated-applications).

How, as `officecloud_cognito` does:

* Write `src/main/resources/META-INF/officecloud/description.json`, with `name`, `summary`, `useWhen`, `configuration` and `guide`, and the guide, `description.md`, beside it.
* Write the worked examples as an example application in the test sources, its back end written as the template's `Application` is, and its API paths in `src/test/example/officefloor/rest`.
* Show them in the guide with a line `%{snippet|id=<id>|file=<file>}`, as OfficeFloor's tutorials do, marking the lines in the file with `START SNIPPET: <id>` and `END SNIPPET: <id>`. Without an id, the whole file is shown.
* Run the goal `officecloud:description` of OfficeCloud's Maven plugin. It puts the snippets in, checks the description, and compiles the example application as an application's build does. It writes the `services` from what the example describes, put together as a deployment is, so never write them by hand. Keep `officecloud_lambda` off the component's test class path, or its hosting is listed as the component's.
* Manage the component in a BOM with the property `officecloud.catalogue` set to `true`, as OfficeCloud's BOM does, so OfficeBuild's catalogue reads its jar.

## 11. Documentation

* For developers: how it works, and how to diagnose problems. Its guide is published on cloud.officefloor.net, as its page. Add it to `site/site.json`, and give its `pom.xml` the page as its `<url>`.
* For owners: what it does, in plain words.

## 12. Maintenance

* A named owner who answers issues.
* Support for each new OfficeFloor and OfficeCloud version within an agreed time.
* Notice before a module is withdrawn.

## 13. Rules for generated applications

OfficeAssistant's generator follows these in every application it writes. Reviews and tests of generated code check them.

* **GET only reads.** Anything that creates, changes or deletes data uses POST, PUT, PATCH or DELETE. OfficeCloud's cross site check lets GET through unchecked, as the web's rules say GET only reads. A GET that changes data can be set off by an image or link on the same site, by a browser loading links ahead, by a link preview, by going back or refreshing, or by a cache.
* **A DELETE has no body.** AWS refuses one that has, even with the SHA 256 of its body, as CloudFront's signature does not match. Found on 28 December 2026, in an application live on AWS. The local function URL refuses it too, so it is found before going live. The path names what to delete, and a deletion needing more is a POST.
* **Never log request bodies, headers, cookies or tokens.** They can hold passwords, codes and session cookies.
* **Never put request values into an error message.** Unhandled errors are logged, and may be sent back to the browser.
* **Catch bad input and answer `400`,** with a fixed message that does not repeat the input, as the sign in endpoints do.

See open question 31 in [decisions](decisions.md) for the logging check behind the last three.

## 14. Saving and restoring its data

A module that keeps data in AWS can save it, and restore it into a fresh deployment of the same application.
A save is a seed of what is live: the module writes its data in its own seed format, so the same files can be read, checked and loaded.
For now this serves the end to end tests, which save a stage once reached and restore it in place of replaying every step. It is not yet offered to people.

* **The module saves what it owns,** never AWS Emulator or a service's own snapshot. So each new capability brings its own save and restore, and nothing in AWS is kept that OfficeCloud does not understand.
* Its `SeedType` saves with `save` and restores with `restore`. `restore` loads into a part just deployed, like `load`, but into the deployed part, not only the one run locally.
* **Secrets are never saved.** A restore asks for them again, as going live does. A generated key is made again, so what it protected, such as a session, is gone, and people sign in again.
* **Passwords are never saved,** as AWS never gives them out. A restored user's password is asked for again, as an answer named for the user. Without one, the user must set a new password.
* **Identifiers made by AWS are made again,** such as a user's `sub`. A restore never writes a saved one back. Data that names one must name what the person chose instead, such as the user name.
* What lapses by itself, such as an item with an expiry, is not saved.
* What CloudFormation or the work after deployment makes again from the code is not saved.
* The module's tests prove it, against AWS Emulator: save, restore into a fresh deployment, then save again, and the two saves are the same.
