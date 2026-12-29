# OfficeCloud

Cloud services for [OfficeFloor](https://framework.officefloor.net) applications.

OfficeCloud gives an OfficeFloor application configuration, secrets, a database, sign in, file storage and email, ready to use.
Application code asks for what it needs through a generic interface. It never calls a cloud SDK directly.
The same build runs on a laptop against AWS Emulator, and on AWS.
Each module produces its own CloudFormation from its configuration, so the deployment comes from the modules the application uses.

AWS comes first. Azure may follow.

The website is [cloud.officefloor.net](https://cloud.officefloor.net). Each component has a page there, and the tutorials are at [build.officefloor.net](https://build.officefloor.net).

## Why

AI is taking over much of the work junior developers once learned on, so fewer of them get the chance to gain experience.
AI also brings down what custom software costs to build.
OfficeAssistant aims to make custom software affordable for small businesses, a market that could rarely pay for it before.
A bigger market means more work where junior developers can help small businesses with their IT, and gain experience doing it.

## Status

Early design. Nothing is released yet.

## Documents

* [Design](docs/design.md)
* [Decisions and open questions](docs/decisions.md)
* [Milestone 1: emulator spike](docs/milestone-1-emulator-spike.md)
* [AWS Emulator](docs/aws-emulator.md)
* [AWS services](docs/aws-services.md)
* [Environments and secrets](docs/environments-and-secrets.md)
* [Module contract](docs/module-contract.md)
* [Build and release](docs/build-and-release.md)

## Licence

[Apache 2.0](LICENSE.txt)
