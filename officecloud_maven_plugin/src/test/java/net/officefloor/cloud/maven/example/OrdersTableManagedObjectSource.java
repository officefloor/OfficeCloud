package net.officefloor.cloud.maven.example;

import java.util.List;
import java.util.Map;

import net.officefloor.cloud.cloudformation.AwsDeployment;
import net.officefloor.frame.api.build.None;
import net.officefloor.frame.api.managedobject.ManagedObject;
import net.officefloor.frame.api.managedobject.source.impl.AbstractManagedObjectSource;

/**
 * Stands in for a component, describing a table while compiling, as a
 * component's managed object source does. The plugin is built before the
 * components, so can not use them in its tests.
 *
 * @author Daniel Sagenschneider
 */
public class OrdersTableManagedObjectSource extends AbstractManagedObjectSource<None, None> implements ManagedObject {

	@Override
	protected void loadSpecification(SpecificationContext context) {
		// No properties
	}

	@Override
	protected void loadMetaData(MetaDataContext<None, None> context) throws Exception {
		context.setObjectClass(OrdersTableManagedObjectSource.class);
		AwsDeployment.getCurrent().ifPresent((deployment) -> {
			deployment.getTemplate().addResource("TableOrders", "AWS::DynamoDB::Table",
					Map.of("TableName", "orders"));
			deployment.getTemplate().allow(List.of("dynamodb:GetItem"), Map.of("Fn::GetAtt", List.of("TableOrders", "Arn")));
		});
	}

	@Override
	protected ManagedObject getManagedObject() throws Throwable {
		return this;
	}

	@Override
	public Object getObject() throws Throwable {
		return this;
	}

}
