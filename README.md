# OfficeCloud

Cloud services for [OfficeFloor](https://officefloor.net) applications.

OfficeCloud gives an OfficeFloor application configuration, secrets, a database, sign in, file storage and email, ready to use.
Application code asks for what it needs through a generic interface. It never calls a cloud SDK directly.
The same build runs on a laptop against AWS Emulator, and on AWS.
Each module produces its own CloudFormation from its configuration, so the deployment comes from the modules the application uses.

AWS comes first. Azure may follow.

Documentation and tutorials will be at [cloud.officefloor.net](https://cloud.officefloor.net).

## Status

Early design. Nothing is released yet. See the [design](docs/design.md).

## Licence

[Apache 2.0](LICENSE.txt)
