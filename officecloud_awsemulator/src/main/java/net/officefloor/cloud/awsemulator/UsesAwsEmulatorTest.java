package net.officefloor.cloud.awsemulator;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;

/**
 * {@link Test} that uses AWS Emulator. Skipped when
 * <code>OFFICECLOUD_EMULATOR_AVAILABLE</code> is <code>false</code>.
 *
 * @author Daniel Sagenschneider
 */
@Target({ ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Tag("aws-emulator")
@DisabledIfSystemProperty(named = AbstractAwsEmulatorConnectJunit.AVAILABLE_SYSTEM_PROPERTY, matches = "(?i)false")
@DisabledIfEnvironmentVariable(named = AbstractAwsEmulatorConnectJunit.AVAILABLE_ENVIRONMENT_VARIABLE, matches = "(?i)false")
@Test
public @interface UsesAwsEmulatorTest {
}
