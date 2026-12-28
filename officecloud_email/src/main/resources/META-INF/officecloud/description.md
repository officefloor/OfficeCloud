# Email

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

%{snippet|id=email|file=src/test/java/net/officefloor/cloud/email/example/Application.java}

The whole of `Application.java` is then:

%{snippet|id=application|file=src/test/java/net/officefloor/cloud/email/example/Application.java}

## Sending

A step takes `EmailSender` and sends an `Email` built with `to`, `cc`, `bcc`, `replyTo`, `subject`, and `text`, `html` or both:

%{snippet|id=send|file=src/test/java/net/officefloor/cloud/email/example/SendReceipt.java}

Its API path, `api/receipts.POST.yml`, naming the application's own class in place of this:

%{snippet|file=src/test/example/officefloor/rest/api/receipts.POST.yml}

Sending throws `EmailException` when SES refuses the email. Handle it once, in `app/src/main/resources/officefloor/escalation/net.officefloor.cloud.email.EmailException.yml`:

%{snippet|file=src/test/example/officefloor/escalation/net.officefloor.cloud.email.EmailException.yml}

answered by:

%{snippet|id=failed|file=src/test/java/net/officefloor/cloud/email/example/HandleEmailFailed.java}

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
