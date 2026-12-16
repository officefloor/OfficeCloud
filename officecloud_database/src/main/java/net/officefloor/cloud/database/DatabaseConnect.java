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
	 * Where to connect in place of a managed cluster, for testing.
	 */
	public static class Target {

		private final String host;

		private final int port;

		private final String sslMode;

		/**
		 * Instantiate.
		 *
		 * @param host    Host.
		 * @param port    Port.
		 * @param sslMode PostgreSQL SSL mode, such as <code>disable</code>.
		 */
		public Target(String host, int port, String sslMode) {
			this.host = host;
			this.port = port;
			this.sslMode = sslMode;
		}

		public String getHost() {
			return this.host;
		}

		public int getPort() {
			return this.port;
		}

		public String getSslMode() {
			return this.sslMode;
		}
	}

	/**
	 * Override of where a managed cluster is connected to, for testing.
	 */
	private static final ThreadLocal<Target> targetOverride = new ThreadLocal<>();

	/**
	 * <p>
	 * Connects a managed cluster's data source somewhere else, for the current
	 * thread.
	 * <p>
	 * This is for testing: AWS Emulator's DSQL cannot yet run the SQL JPA sends,
	 * so tests connect to a local PostgreSQL while the cluster itself is still
	 * created from the template.
	 *
	 * @param target {@link Target}. <code>null</code> to clear the override.
	 */
	public static void setTarget(Target target) {
		if (target != null) {
			targetOverride.set(target);
		} else {
			targetOverride.remove();
		}
	}

	/**
	 * Obtains the override of where a managed cluster is connected to.
	 *
	 * @return {@link Target}, or <code>null</code> if none.
	 */
	public static Target getTarget() {
		return targetOverride.get();
	}

	/**
	 * Whether the database is the PostgreSQL standing in for DSQL locally.
	 */
	private static final ThreadLocal<Boolean> localOverride = new ThreadLocal<>();

	/**
	 * <p>
	 * Marks the database as the PostgreSQL standing in for DSQL locally, for the
	 * current thread.
	 * <p>
	 * The data source then applies the migrations as it starts, refusing what
	 * DSQL refuses, as there is no deploy to apply them. On AWS they are applied
	 * once for each deploy, never as the application starts.
	 *
	 * @param isLocal <code>true</code> if the local stand in.
	 */
	public static void setLocal(boolean isLocal) {
		if (isLocal) {
			localOverride.set(Boolean.TRUE);
		} else {
			localOverride.remove();
		}
	}

	/**
	 * Indicates whether the database is the PostgreSQL standing in for DSQL
	 * locally.
	 *
	 * @return <code>true</code> if the local stand in.
	 */
	public static boolean isLocal() {
		return Boolean.TRUE.equals(localOverride.get());
	}

	/**
	 * Obtains the DSQL endpoint of a cluster on AWS.
	 *
	 * @param identifier Cluster identifier.
	 * @param region     {@link Region}.
	 * @return Endpoint.
	 */
	public static String getAwsEndpoint(String identifier, Region region) {
		return identifier + ".dsql." + region.id() + ".on.aws";
	}

	/**
	 * All access via static methods.
	 */
	private DatabaseConnect() {
	}

}
