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

## 5. Deployment contribution

* The module produces its own CloudFormation resources from its configuration and the target environment.
* It declares the settings the running application needs from those resources.
* It provides local setup that creates the same resources by direct API calls against the emulator, and seeds sample data.
* See [design](design.md#deployment-with-cloudformation).

## 6. Least access

* The module declares the IAM permissions it needs, as policy statements in its contribution.
* It must not ask for more than it uses. Wildcard actions and resources need a written reason.

## 7. Three environments

The module works in local, UAT and production without code changes. Only configuration differs.
See [environments and secrets](environments-and-secrets.md).

## 8. Cost declaration

* State what the module costs to run in each environment.
* State any free allowance, and when charges begin.
* A module with a cost before the application has revenue breaks the zero cost promise. It must be clearly labelled as optional.

## 9. Security

* Dependency scan with no known serious vulnerabilities.
* Licence check of every dependency. Every licence must be compatible with Apache 2.0.
* A software bill of materials.
* Signed release artifacts.
* No telemetry without consent.

## 10. Description for AI

OfficeBuilder's AI coding model wires modules in. Each module provides:

* What it does, in plain words.
* How to configure it and connect to it.
* Worked examples.
* Any rules the generator must follow, such as "use the common interface unless the feature needs this vendor specific call".

## 11. Documentation

* For developers: how it works, and how to diagnose problems. Published on cloud.officefloor.net, with a runnable tutorial.
* For owners: what it does and what it costs, in plain words.

## 12. Maintenance

* A named owner who answers issues.
* Support for each new OfficeFloor and OfficeCloud version within an agreed time.
* Notice before a module is withdrawn.
