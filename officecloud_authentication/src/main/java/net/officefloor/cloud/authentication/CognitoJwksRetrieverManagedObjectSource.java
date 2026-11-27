package net.officefloor.cloud.authentication;

import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.CoordinatingManagedObject;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.ObjectRegistry;
import net.officefloor.frame.api.managedobject.source.ManagedObjectSource;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;
import net.officefloor.web.jwt.jwks.JwksRetriever;

/**
 * {@link ManagedObjectSource} providing the {@link JwksRetriever} for Cognito,
 * so OfficeFloor's JWT security can check Cognito tokens.
 *
 * @author Daniel Sagenschneider
 */
public class CognitoJwksRetrieverManagedObjectSource
		extends AbstractManagedObjectSource<CognitoJwksRetrieverManagedObjectSource.Dependencies, None> {

	/**
	 * Dependencies.
	 */
	public static enum Dependencies {
		COGNITO_LOGIN
	}

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No properties, as configured by CognitoLoginManagedObjectSource
	}

	@Override
	protected void loadMetaData(MetaDataContext<Dependencies, None> context) throws Exception {
		context.setObjectClass(JwksRetriever.class);
		context.setManagedObjectClass(JwksRetrieverManagedObject.class);
		context.addDependency(Dependencies.COGNITO_LOGIN, CognitoLogin.class);
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return new JwksRetrieverManagedObject();
	}

	/**
	 * {@link ManagedObject} for the {@link JwksRetriever}.
	 */
	private static class JwksRetrieverManagedObject implements CoordinatingManagedObject<Dependencies> {

		private JwksRetriever retriever;

		@Override
		public void loadObjects(ObjectRegistry<Dependencies> registry) throws Throwable {
			CognitoLogin login = (CognitoLogin) registry.getObject(Dependencies.COGNITO_LOGIN);
			this.retriever = login::retrieveJwks;
		}

		@Override
		public Object getObject() throws Throwable {
			return this.retriever;
		}
	}

}
