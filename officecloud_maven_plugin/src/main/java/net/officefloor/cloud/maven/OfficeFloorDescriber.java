package net.officefloor.cloud.maven;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * <p>
 * Compiles an OfficeFloor application to write its component definition, as
 * its modules describe their infrastructure while compiling.
 * <p>
 * The application is loaded in its own class loader, with its own versions of
 * OfficeFloor and OfficeCloud. So every call into it is made through that class
 * loader, and the deployment its modules see is the one set here. Compiling
 * has no side effects: nothing is opened, and AWS is never called.
 *
 * @author Daniel Sagenschneider
 */
public class OfficeFloorDescriber {

	private static final String CLOUDFORMATION = "net.officefloor.cloud.cloudformation.";

	/**
	 * Compiles the application and writes its definition.
	 *
	 * @param loader     {@link ClassLoader} of the application.
	 * @param component  Name of the component.
	 * @param properties OfficeFloor properties, such as
	 *                   <code>officecloud.lambda.name</code>.
	 * @return Definition, as JSON.
	 * @throws Exception If fails to compile, with OfficeFloor's message.
	 */
	public static String describe(ClassLoader loader, String component, Map<String, String> properties)
			throws Exception {
		Thread thread = Thread.currentThread();
		ClassLoader previous = thread.getContextClassLoader();
		thread.setContextClassLoader(loader);
		try {
			// Collect what the modules describe, without AWS
			Class<?> deploymentClass = load(loader, CLOUDFORMATION + "AwsDeployment");
			Object deployment = deploymentClass
					.getConstructor(load(loader, CLOUDFORMATION + "AwsDeployment$ClientConfigurer"),
							load(loader, CLOUDFORMATION + "AwsDeployment$Deployer"))
					.newInstance(null, null);
			Method setCurrent = deploymentClass.getMethod("setCurrent", deploymentClass);
			setCurrent.invoke(null, deployment);
			try {
				Class<?> compilerClass = load(loader, "net.officefloor.compile.OfficeFloorCompiler");
				Object compiler = compilerClass.getMethod("newOfficeFloorCompiler", ClassLoader.class).invoke(null,
						loader);
				Method addProperty = compilerClass.getMethod("addProperty", String.class, String.class);
				for (Map.Entry<String, String> property : properties.entrySet()) {
					addProperty.invoke(compiler, property.getKey(), property.getValue());
				}
				Object officeFloor = load(loader, "net.officefloor.compile.impl.issues.FailCompilerIssues")
						.getMethod("compile", compilerClass, String.class).invoke(null, compiler, "OfficeFloor");
				if (officeFloor == null) {
					throw new IllegalStateException("OfficeFloor failed to compile");
				}
			} finally {
				setCurrent.invoke(null, new Object[] { null });
			}

			// What the component added
			Class<?> templateClass = load(loader, CLOUDFORMATION + "CloudFormationTemplate");
			Object template = deploymentClass.getMethod("getTemplate").invoke(deployment);
			return (String) load(loader, CLOUDFORMATION + "ComponentDefinition")
					.getMethod("write", templateClass, String.class).invoke(null, template, component);

		} catch (InvocationTargetException ex) {
			Throwable cause = ex.getCause();
			throw new IllegalStateException(String.valueOf(cause), cause);
		} finally {
			thread.setContextClassLoader(previous);
		}
	}

	/**
	 * <p>
	 * Describes the application in a JVM of its own, run with the application's
	 * class path, as when OfficeFloor starts. OfficeFloor compiles generated code
	 * while compiling, which needs the JVM's class path to be the
	 * application's.
	 * <p>
	 * Arguments: the component's name, the file to write the definition to, then
	 * OfficeFloor properties as <code>name=value</code>.
	 *
	 * @param arguments Arguments.
	 */
	public static void main(String... arguments) {
		try {
			Map<String, String> properties = new java.util.LinkedHashMap<>();
			for (int i = 2; i < arguments.length; i++) {
				int equals = arguments[i].indexOf('=');
				properties.put(arguments[i].substring(0, equals), arguments[i].substring(equals + 1));
			}
			String definition = describe(ClassLoader.getSystemClassLoader(), arguments[0], properties);
			java.nio.file.Files.writeString(java.nio.file.Path.of(arguments[1]), definition,
					java.nio.charset.StandardCharsets.UTF_8);
		} catch (Throwable ex) {
			System.err.println(ex.getMessage());
			System.exit(1);
		}
		System.exit(0);
	}

	private static Class<?> load(ClassLoader loader, String className) throws ClassNotFoundException {
		try {
			return loader.loadClass(className);
		} catch (ClassNotFoundException ex) {
			throw new ClassNotFoundException(className
					+ " is not on the application's class path. Does it depend on OfficeFloor and officecloud_cloudformation?",
					ex);
		}
	}

	private OfficeFloorDescriber() {
	}

}
