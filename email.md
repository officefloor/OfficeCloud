# Email

> **When to use it.** The application must email people itself, such as a receipt or a reminder, and the person agrees to email costing money for each one sent. Sign in sends its own emails without this.
>
> This is the guide an AI reads of `email` through OfficeBuild's MCP server, so it speaks to the AI. The person is whoever the application is for.

Sends email from the application through Amazon SES, from an address at a domain the person owns.

It is optional. SES has no lasting free allowance, so each email sent costs money. Add it only when the application must email people itself, and the person agrees. Sign in sends its own emails, such as codes to reset a password, without this.

Steps use `EmailSender` and `Email`, from `net.officefloor.cloud.email`, never SES itself.

## Adding it

Ask the person for the address to send from, at a domain they own. When the application has a domain of its own, which is `domain` in `officecloud/lambda.properties` when chosen, suggest an address at it, such as `hello@bloom-shop.com`, as sending from it needs nothing more set up.

Add the dependency to `app/pom.xml`, without a version, as the platform names it:

```xml
<dependency>
	<groupId>net.officefloor.cloud</groupId>
	<artifactId>officecloud_email</artifactId>
</dependency>
```

Then add the sender to `extend` in `Application.java`, with the person's address:

```java
OfficeArchitect office = context.getOfficeArchitect();

// Sends email from the person's own address, at their domain
OfficeManagedObjectSource email = office.addOfficeManagedObjectSource("EMAIL",
		EmailSenderManagedObjectSource.class.getName());
email.addProperty(EmailSenderManagedObjectSource.PROPERTY_FROM, "orders@example.com");
email.addOfficeManagedObject("EMAIL", ManagedObjectScope.THREAD);
```

The whole of `Application.java` is then:

```java
import net.officefloor.cloud.ses.EmailSenderManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, sending email.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		OfficeArchitect office = context.getOfficeArchitect();

		// Sends email from the person's own address, at their domain
		OfficeManagedObjectSource email = office.addOfficeManagedObjectSource("EMAIL",
				EmailSenderManagedObjectSource.class.getName());
		email.addProperty(EmailSenderManagedObjectSource.PROPERTY_FROM, "orders@example.com");
		email.addOfficeManagedObject("EMAIL", ManagedObjectScope.THREAD);
	}

}
```

## Sending

A step takes `EmailSender` and sends an `Email` built with `to`, `cc`, `bcc`, `replyTo`, `subject`, and `text`, `html` or both:

```java
import net.officefloor.cloud.email.Email;
import net.officefloor.cloud.email.EmailException;
import net.officefloor.cloud.email.EmailSender;
import net.officefloor.web.HttpObject;

/**
 * Emails a receipt.
 */
public class SendReceipt {

	@HttpObject
	public static class ReceiptRequest {
		public String email;
		public String total;
	}

	public void send(ReceiptRequest request, EmailSender sender) throws EmailException {
		sender.send(Email.builder().to(request.email).subject("Your receipt")
				.text("Thank you for your order of " + request.total + ".").build());
	}
}
```

Its API path, `api/receipts.POST.yml`, naming the application's own class in place of this:

```yaml
send:
  class: net.officefloor.cloud.email.example.SendReceipt
```

Sending throws `EmailException` when SES refuses the email. Handle it once, in `app/src/main/resources/officefloor/escalation/net.officefloor.cloud.email.EmailException.yml`:

```yaml
handle:
  class: net.officefloor.cloud.email.example.HandleEmailFailed
```

answered by:

```java
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers 502 when the email could not be sent, so the page says so.
 */
public class HandleEmailFailed {

	public void handle(ServerHttpConnection connection) {
		connection.getResponse().setStatus(HttpStatus.BAD_GATEWAY);
	}
}
```

## Trying it

Run locally, every email is caught on the person's computer and nobody receives it, whoever it is to. The person reads them by pressing Show messages in Office Assistant, where each shows as it will look. Read them yourself with OfficeBuild's `messages`, to check an email was sent and says what it should.

## Before email reaches people

* SES sends only once the domain is verified, through three records in the domain's DNS. Deploying adds them for the application's own domain, or any other in the account's Route 53 with `route53` set to `true`. Otherwise the person adds them at their DNS provider, which SES's console lists, or sets `verify` to `address` and follows the link SES emails.
* A new AWS account starts in SES's sandbox, sending only to addresses that are verified, up to 200 a day. Leaving it is a request the person makes to AWS, reviewed in about 4 days. Tell the person this before they rely on email.

## Rules

* Send only what the person asked for. Never send email in bulk or to people who did not ask for it, as SES stops an account whose emails bounce or are marked as unwanted.
* Never put a password, code or token in an email the application sends. Sign in sends its own.
* Never log an email's addresses or content.
* Send at most one email for each thing a person does, so a click can not send many.

## Configuration

| Property | Is |
| --- | --- |
| `from` | The address emails are sent from, such as orders@example.com, at a domain the person owns, best the application's own when it has one. Required. Ask the person for it. |
| `verify` | domain, the default, to verify the whole domain of the from address, by adding three records to its DNS. address to verify only the from address, by following a link SES emails to it, for a person who can not change the domain's DNS. |
| `route53` | true when the from address is at another domain kept in Amazon Route 53, so its records are added without the person. Not needed for the application's own domain, whose records are always added. A Route 53 domain costs money each month. |
| `configuration.set` | An SES configuration set to send with. Rarely needed. |
