# Using OfficeCloud

OfficeCloud gives an [OfficeFloor](https://framework.officefloor.net/AGENTS.md) application its cloud services, on AWS. The application's code asks for what it needs as a parameter, and never calls an AWS SDK.

* Start from the application [OfficeBuild](https://build.officefloor.net/AGENTS.md) makes. It names the version of every component, so never give one yourself.
* Read a component's page before using it, and follow it. Each is `https://cloud.officefloor.net/<name>.md`, listed in https://cloud.officefloor.net/llms.txt.
* Add a component as two parts: its dependency in `app/pom.xml`, without a version, and its lines in `Application.java`, as its page shows. With OfficeBuild's MCP server, `add_component` adds the dependency.
* Add a component only when the application needs it. Each adds code, and may add cost. Its page says what it costs.
* Keep data in the key value store first. Use the database only when the data needs it, as its page says.
* Everything runs on AWS Emulator on this computer, so no AWS account is needed until the application is deployed.
* Never write CloudFormation. Each component describes its own infrastructure, with only the access it needs.
* Never put a secret in code, a file or a log. OfficeCloud keeps each secret in the person's AWS account.
* For signing in, `cognito` is the base. Each way of signing in is a plug in: see https://authentication.officefloor.net/llms.txt.
