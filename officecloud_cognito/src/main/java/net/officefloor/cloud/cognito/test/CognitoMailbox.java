package net.officefloor.cloud.cognito.test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import net.officefloor.cloud.awsemulator.AbstractAwsEmulatorConnectJunit;
import net.officefloor.cloud.cloudformation.AfterDeploymentContext;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.cloudwatchlogs.CloudWatchLogsClient;
import software.amazon.awssdk.services.cloudwatchlogs.model.FilteredLogEvent;
import software.amazon.awssdk.services.cloudwatchlogs.model.ResourceNotFoundException;
import software.amazon.awssdk.services.iam.IamClient;
import software.amazon.awssdk.services.kms.KmsClient;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.Runtime;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * <p>
 * Reads the codes and temporary passwords Cognito emails, in AWS Emulator, so
 * tests of sign up, invitations and password reset run end to end.
 * <p>
 * The user pool sends its email through a custom email sender function in the
 * emulator, which writes the event to its log. Cognito encrypts the code with a
 * KMS key, and {@link EncryptedCode} decrypts it. A deployed user pool does not
 * use this: Cognito sends the email itself.
 * <p>
 * Needs the <code>kms</code>, <code>lambda</code> and
 * <code>cloudwatchlogs</code> modules of the AWS SDK as test dependencies.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoMailbox implements AutoCloseable {

	/**
	 * Prefix of the log line holding an email event.
	 */
	private static final String LOG_PREFIX = "OFFICECLOUD_EMAIL ";

	/**
	 * Function writing each email event to its log.
	 */
	private static final String FUNCTION_SOURCE = "import json\n\ndef lambda_handler(event, context):\n"
			+ "    print('" + LOG_PREFIX + "' + json.dumps(event))\n    return event\n";

	private static final ObjectMapper mapper = new ObjectMapper();

	private final IamClient iam;

	private final KmsClient kms;

	private final LambdaClient lambda;

	private final CloudWatchLogsClient logs;

	private final String functionName;

	private final String functionArn;

	private final String keyArn;

	private final String roleName;

	/**
	 * Policy letting the function write to its log, as AWS Emulator, like AWS,
	 * writes a function's output to its log only when its role may.
	 */
	private static final String LOGGING_POLICY = "arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole";

	private final Set<String> read = new HashSet<>();

	/**
	 * Emails sent, by the id of their log event.
	 */
	private final Map<String, Email> sent = new LinkedHashMap<>();

	/**
	 * Instantiate, creating the key, role and function in the emulator.
	 *
	 * @param emulator AWS Emulator.
	 * @throws Exception If fails to create the function.
	 */
	public CognitoMailbox(AbstractAwsEmulatorConnectJunit emulator) throws Exception {
		this(emulator.client(IamClient.builder()), emulator.client(KmsClient.builder()),
				emulator.client(LambdaClient.builder()), emulator.client(CloudWatchLogsClient.builder()));
	}

	/**
	 * Instantiate for an application running locally, creating the key, role and
	 * function in the emulator it is deployed to.
	 *
	 * @param context {@link AfterDeploymentContext} of what was deployed.
	 * @throws Exception If fails to create the function.
	 */
	public CognitoMailbox(AfterDeploymentContext context) throws Exception {
		this(context.configure(IamClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder())).build(),
				context.configure(KmsClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder())).build(),
				context.configure(LambdaClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder())).build(),
				context.configure(CloudWatchLogsClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder()))
						.build());
	}

	private CognitoMailbox(IamClient iam, KmsClient kms, LambdaClient lambda, CloudWatchLogsClient logs)
			throws Exception {
		this.iam = iam;
		this.kms = kms;
		this.lambda = lambda;
		this.logs = logs;

		// Key Cognito encrypts the codes with
		this.keyArn = this.kms.createKey((request) -> request.description("OfficeCloud test email codes"))
				.keyMetadata().arn();

		// Function writing each email to its log
		ByteArrayOutputStream zipBytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(zipBytes)) {
			zip.putNextEntry(new ZipEntry("lambda_function.py"));
			zip.write(FUNCTION_SOURCE.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		this.functionName = "officecloud-email-" + Long.toHexString(System.nanoTime());

		// Role the function runs as, which Lambda must be allowed to assume
		this.roleName = this.functionName;
		String roleArn = this.iam.createRole((request) -> request.roleName(this.roleName).assumeRolePolicyDocument(
				"{\"Version\":\"2012-10-17\",\"Statement\":[{\"Effect\":\"Allow\","
						+ "\"Principal\":{\"Service\":\"lambda.amazonaws.com\"},\"Action\":\"sts:AssumeRole\"}]}"))
				.role().arn();
		this.iam.attachRolePolicy((request) -> request.roleName(this.roleName).policyArn(LOGGING_POLICY));
		this.functionArn = this.lambda.createFunction((request) -> request.functionName(this.functionName)
				.runtime(Runtime.PYTHON3_12).role(roleArn)
				.handler("lambda_function.lambda_handler")
				.code((code) -> code.zipFile(SdkBytes.fromByteArray(zipBytes.toByteArray())))).functionArn();
		this.lambda.waiter().waitUntilFunctionActive((request) -> request.functionName(this.functionName));
	}

	/**
	 * Obtains the ARN of the KMS key for the user pool's
	 * <code>LambdaConfig.KMSKeyID</code>.
	 *
	 * @return ARN of the key.
	 */
	public String getKeyArn() {
		return this.keyArn;
	}

	/**
	 * Obtains the ARN of the function for the user pool's
	 * <code>LambdaConfig.CustomEmailSender</code>.
	 *
	 * @return ARN of the function.
	 */
	public String getFunctionArn() {
		return this.functionArn;
	}

	/**
	 * Allows the user pool to call the function.
	 *
	 * @param userPoolArn ARN of the user pool.
	 */
	public void allow(String userPoolArn) {
		this.lambda.addPermission((request) -> request.functionName(this.functionName).statementId("cognito")
				.action("lambda:InvokeFunction").principal("cognito-idp.amazonaws.com").sourceArn(userPoolArn));
	}

	/**
	 * Obtains the next code, or temporary password, emailed to a user and not
	 * yet read. Waits a few seconds for it to arrive.
	 *
	 * @param username User name, as Cognito knows the user.
	 * @return Code, or temporary password.
	 * @throws IllegalStateException If none arrives.
	 */
	public String code(String username) {
		long end = System.currentTimeMillis() + 10_000;
		do {
			try {
				for (FilteredLogEvent event : this.logs
						.filterLogEvents((request) -> request.logGroupName("/aws/lambda/" + this.functionName))
						.events()) {
					String message = event.message();
					if ((!message.startsWith(LOG_PREFIX)) || this.read.contains(event.eventId())) {
						continue;
					}
					JsonNode email = mapper.readTree(message.substring(LOG_PREFIX.length()));
					if (username.equals(email.path("userName").asString())) {
						this.read.add(event.eventId());
						return EncryptedCode.decrypt(email.path("request").path("code").asString(), this.kms);
					}
				}
			} catch (ResourceNotFoundException ex) {
				// No email yet
			}
			try {
				Thread.sleep(200);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				break;
			}
		} while (System.currentTimeMillis() < end);
		throw new IllegalStateException("No email for " + username);
	}

	/**
	 * An email Cognito sent.
	 *
	 * @param id       Id of the email.
	 * @param username User name, as Cognito knows the user.
	 * @param address  Address it is to, or the user name when Cognito gives none.
	 * @param kind     What it is for, such as <code>ForgotPassword</code>.
	 * @param code     Code, or temporary password.
	 * @param sent     When sent, in milliseconds since the epoch.
	 */
	public static record Email(String id, String username, String address, String kind, String code, long sent) {

		/**
		 * Never the code.
		 */
		@Override
		public String toString() {
			return "Email[" + this.kind + " " + this.id + "]";
		}
	}

	/**
	 * Obtains every email Cognito sent, oldest first. Each is decrypted once, so
	 * this may be asked often.
	 *
	 * @return {@link Email} instances.
	 */
	public synchronized List<Email> emails() {
		try {
			for (FilteredLogEvent event : this.logs
					.filterLogEvents((request) -> request.logGroupName("/aws/lambda/" + this.functionName))
					.events()) {
				String message = event.message();
				if (!message.startsWith(LOG_PREFIX) || this.sent.containsKey(event.eventId())) {
					continue;
				}
				JsonNode email = mapper.readTree(message.substring(LOG_PREFIX.length()));
				String username = email.path("userName").asString();
				String trigger = email.path("triggerSource").asString();
				this.sent.put(event.eventId(), new Email(event.eventId(), username,
						email.path("request").path("userAttributes").path("email").asString(username),
						trigger.startsWith("CustomEmailSender_") ? trigger.substring("CustomEmailSender_".length())
								: trigger,
						EncryptedCode.decrypt(email.path("request").path("code").asString(), this.kms),
						event.timestamp()));
			}
		} catch (ResourceNotFoundException ex) {
			// No email yet
		}
		return new ArrayList<>(this.sent.values());
	}

	@Override
	public void close() {
		try {
			this.lambda.deleteFunction((request) -> request.functionName(this.functionName));
			this.kms.scheduleKeyDeletion((request) -> request.keyId(this.keyArn).pendingWindowInDays(7));
			this.iam.detachRolePolicy((request) -> request.roleName(this.roleName).policyArn(LOGGING_POLICY));
			this.iam.deleteRole((request) -> request.roleName(this.roleName));
		} finally {
			this.iam.close();
			this.kms.close();
			this.lambda.close();
			this.logs.close();
		}
	}

}
