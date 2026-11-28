package net.officefloor.cloud.ses;

import software.amazon.awssdk.services.sesv2.model.PutAccountSuppressionAttributesRequest;
import software.amazon.awssdk.services.sesv2.model.SuppressionListReason;

/**
 * <p>
 * Settings for the SES account, kept in one place so the emulator set up and
 * the deployment use the same ones.
 * <p>
 * SES pauses an account whose bounce or complaint rates run high, so an
 * address that bounces or complains is never mailed again. SES's account level
 * suppression list does this for free: a hard bounce or a complaint adds the
 * address, and later emails to it are accepted but not delivered.
 *
 * @author Daniel Sagenschneider
 */
public class SesAccountSettings {

	/**
	 * Applies the suppression list settings: addresses that hard bounce or
	 * complain are not mailed again.
	 *
	 * @param request {@link PutAccountSuppressionAttributesRequest.Builder}.
	 * @return The same {@link PutAccountSuppressionAttributesRequest.Builder}.
	 */
	public static PutAccountSuppressionAttributesRequest.Builder suppression(
			PutAccountSuppressionAttributesRequest.Builder request) {
		return request.suppressedReasons(SuppressionListReason.BOUNCE, SuppressionListReason.COMPLAINT);
	}

	/**
	 * All access is static.
	 */
	private SesAccountSettings() {
	}

}
