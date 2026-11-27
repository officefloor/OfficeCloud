package net.officefloor.cloud.database;

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.regions.providers.DefaultAwsRegionProviderChain;

/**
 * AWS credentials and Region used to make DSQL tokens.
 *
 * @author Daniel Sagenschneider
 */
public class DatabaseConnect {

	/**
	 * AWS details for making DSQL tokens.
	 */
	public static class AwsDetails {

		/**
		 * {@link AwsCredentialsProvider}.
		 */
		private final AwsCredentialsProvider credentialsProvider;

		/**
		 * {@link Region}.
		 */
		private final Region region;

		/**
		 * Instantiate.
		 *
		 * @param credentialsProvider {@link AwsCredentialsProvider}.
		 * @param region              {@link Region}. May be <code>null</code> for
		 *                            the default Region chain.
		 */
		public AwsDetails(AwsCredentialsProvider credentialsProvider, Region region) {
			this.credentialsProvider = credentialsProvider;
			this.region = region;
		}

		/**
		 * Obtains the {@link AwsCredentialsProvider}.
		 *
		 * @return {@link AwsCredentialsProvider}.
		 */
		public AwsCredentialsProvider getCredentialsProvider() {
			return this.credentialsProvider;
		}

		/**
		 * Obtains the {@link Region}.
		 *
		 * @return {@link Region}. May be <code>null</code>.
		 */
		public Region getRegion() {
			return this.region;
		}
	}

	/**
	 * Override of the {@link AwsDetails}, for testing.
	 */
	private static final ThreadLocal<AwsDetails> override = new ThreadLocal<>();

	/**
	 * <p>
	 * Overrides the AWS credentials and Region, for the current thread.
	 * <p>
	 * This is for testing, such as using AWS Emulator's credentials.
	 *
	 * @param details {@link AwsDetails}. <code>null</code> to clear the override.
	 */
	public static void setAwsDetails(AwsDetails details) {
		if (details != null) {
			override.set(details);
		} else {
			override.remove();
		}
	}

	/**
	 * Obtains the {@link AwsDetails}.
	 *
	 * @param region Configured {@link Region}. May be <code>null</code>.
	 * @return {@link AwsDetails}.
	 */
	public static AwsDetails getAwsDetails(Region region) {
		AwsDetails details = override.get();
		if (details != null) {
			return details;
		}

		// Default uses the standard AWS credential and Region chains
		Region resolved = (region != null) ? region : new DefaultAwsRegionProviderChain().getRegion();
		return new AwsDetails(DefaultCredentialsProvider.builder().build(), resolved);
	}

	/**
	 * All access via static methods.
	 */
	private DatabaseConnect() {
	}

}
