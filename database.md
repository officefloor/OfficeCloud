# Database

> **When to use it.** The application keeps data that is searched, listed or joined, such as customers and their orders, or changed together. Keep data found only by its key, such as settings or entries that expire, in the key value store.
>
> This is the guide an AI reads of `database` through OfficeBuild's MCP server, so it speaks to the AI. The person is whoever the application is for.

Keeps the application's data in tables, in Amazon Aurora DSQL, which speaks PostgreSQL.
Steps read and write it through JPA, with Hibernate, using an `EntityManager`.
The tables are made only by migrations, SQL files applied in order once for each deploy, never by Hibernate.
Hibernate checks the entities match the tables, with `validate`: in the tests and running locally as the application starts, and in the release pipeline once it has migrated the database, before it deploys the code. A release whose entities do not match goes no further, as `schema_not_valid`. So in AWS the application starts without checking, which keeps its first request quick.

Running locally, PostgreSQL stands in for DSQL, and the migrations are applied as the application starts.

## Adding it

Add the dependency to `app/pom.xml`, without a version, as the platform names it:

```xml
<dependency>
	<groupId>net.officefloor.cloud</groupId>
	<artifactId>officecloud_database</artifactId>
</dependency>
```

Then add the database and JPA to `extend` in `Application.java`, once:

```java
OfficeArchitect office = context.getOfficeArchitect();

// The database, a DSQL cluster of the application's own
OfficeManagedObjectSource dataSource = office.addOfficeManagedObjectSource("DATA_SOURCE",
		DatabaseDataSourceManagedObjectSource.class.getName());
dataSource.addOfficeManagedObject("DATA_SOURCE", ManagedObjectScope.THREAD);

// JPA on the database, giving steps an EntityManager
OfficeManagedObjectSource jpa = office.addOfficeManagedObjectSource("JPA",
		DatabaseJpaManagedObjectSource.class.getName());
jpa.addProperty(JpaManagedObjectSource.PROPERTY_PERSISTENCE_UNIT, "app");
jpa.addProperty(JpaManagedObjectSource.PROPERTY_DEPENDENCY_TYPE, DependencyType.datasource.name());
jpa.addOfficeManagedObject("JPA", ManagedObjectScope.THREAD);
```

The whole of `Application.java` is then:

```java
import net.officefloor.cloud.database.DatabaseDataSourceManagedObjectSource;
import net.officefloor.cloud.database.DatabaseJpaManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.jpa.JpaManagedObjectSource;
import net.officefloor.jpa.JpaManagedObjectSource.DependencyType;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, keeping its data in the database.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		OfficeArchitect office = context.getOfficeArchitect();

		// The database, a DSQL cluster of the application's own
		OfficeManagedObjectSource dataSource = office.addOfficeManagedObjectSource("DATA_SOURCE",
				DatabaseDataSourceManagedObjectSource.class.getName());
		dataSource.addOfficeManagedObject("DATA_SOURCE", ManagedObjectScope.THREAD);

		// JPA on the database, giving steps an EntityManager
		OfficeManagedObjectSource jpa = office.addOfficeManagedObjectSource("JPA",
				DatabaseJpaManagedObjectSource.class.getName());
		jpa.addProperty(JpaManagedObjectSource.PROPERTY_PERSISTENCE_UNIT, "app");
		jpa.addProperty(JpaManagedObjectSource.PROPERTY_DEPENDENCY_TYPE, DependencyType.datasource.name());
		jpa.addOfficeManagedObject("JPA", ManagedObjectScope.THREAD);
	}

}
```

Name every entity in `app/src/main/resources/META-INF/persistence.xml`, in the unit `app`, with Hibernate only checking the tables match, `validate`. Use `DatabaseJpaManagedObjectSource`, never Hibernate's own, as only it leaves the check to the release pipeline in AWS:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<persistence xmlns="https://jakarta.ee/xml/ns/persistence"
	xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
	xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_3_0.xsd"
	version="3.0">

	<!-- The schema is made only by the migrations, so Hibernate only checks it -->
	<persistence-unit name="app">
		<class>net.officefloor.cloud.database.example.Customer</class>
		<exclude-unlisted-classes>true</exclude-unlisted-classes>
		<properties>
			<property name="hibernate.hbm2ddl.auto" value="validate" />
		</properties>
	</persistence-unit>

</persistence>
```

## Entities

Each kind of data is an entity, kept in a table of its name. Give it a UUID id, made by Hibernate, as DSQL has no sequences:

```java
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/**
 * A customer, kept in the table <code>customer</code>.
 */
@Entity
public class Customer {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private String name;

	private String email;

	// Added after the first release, so a customer kept before has none
	private Boolean newsletter;

	public boolean isNewsletter() {
		return (this.newsletter != null) && this.newsletter;
	}

	public Customer() {
	}

	public Customer(String name, String email, boolean newsletter) {
		this.name = name;
		this.email = email;
		this.newsletter = newsletter;
	}

	public UUID getId() {
		return this.id;
	}

	public String getName() {
		return this.name;
	}

	public String getEmail() {
		return this.email;
	}
}
```

## Migrations

The tables come from the migrations in `app/src/main/resources/db/migration`, named `V<number>__<what>.sql`, applied in the order of their numbers.
The first makes the table, `V1__create_customer.sql`:

```
-- The customer, as its entity maps it
CREATE TABLE customer (
	id UUID PRIMARY KEY,
	name VARCHAR(255),
	email VARCHAR(255)
);
```

An index is a migration of its own, made with `CREATE INDEX ASYNC`, `V2__index_customer_name.sql`:

```
-- Finds customers by name. DSQL makes the index after the migration ends
CREATE INDEX ASYNC customer_name ON customer (name);
```

A field added later is a column added in a new migration, `V3__add_customer_newsletter.sql`:

```
-- Added after the first release, allowing nulls and with no default, as DSQL requires
ALTER TABLE customer ADD COLUMN newsletter BOOLEAN;
```

## Using it

A step takes `EntityManager`, from `jakarta.persistence`, as a parameter.
What a request changes is saved when it ends, and nothing is saved if it fails.
Never call `getTransaction()`, as OfficeFloor starts and ends the transaction.

A step loading by the id in the path:

```java
import jakarta.persistence.EntityManager;
import net.officefloor.plugin.variable.Out;
import net.officefloor.web.HttpPathParameter;

/**
 * Loads a customer by its id.
 */
public class LoadCustomer {

	public void load(@HttpPathParameter("id") String id, EntityManager entityManager, Out<Customer> customerOut)
			throws CustomerNotFoundException {
		Customer customer = entityManager.find(Customer.class, CustomerNotFoundException.parse(id));
		if (customer == null) {
			throw new CustomerNotFoundException();
		}
		customerOut.set(customer);
	}
}
```

A step adding:

```java
import jakarta.persistence.EntityManager;
import net.officefloor.plugin.variable.Out;
import net.officefloor.web.HttpObject;

/**
 * Adds a customer from the request's body.
 */
public class AddCustomer {

	@HttpObject
	public static class CustomerRequest {
		public String name;
		public String email;
		public boolean newsletter;
	}

	public void add(CustomerRequest request, EntityManager entityManager, Out<Customer> customerOut) {
		Customer customer = new Customer(request.name, request.email, request.newsletter);
		entityManager.persist(customer); // saved when the request ends without failing
		customerOut.set(customer);
	}
}
```

A step searching, with a query naming its parameters, never text joined into it:

```java
import java.util.List;

import jakarta.persistence.EntityManager;
import net.officefloor.web.HttpQueryParameter;
import net.officefloor.web.ObjectResponse;

/**
 * Finds the customers whose name starts with the text asked for.
 */
public class FindCustomers {

	public void find(@HttpQueryParameter("name") String name, EntityManager entityManager,
			ObjectResponse<List<Customer>> response) {
		List<Customer> customers = entityManager
				.createQuery("SELECT c FROM Customer c WHERE c.name LIKE :name ORDER BY c.name", Customer.class)
				.setParameter("name", name + "%").setMaxResults(50).getResultList();
		response.send(customers);
	}
}
```

Their API paths, naming the application's own classes in place of these, `api/customers/{id}.GET.yml`:

```yaml
load:
  class: net.officefloor.cloud.database.example.LoadCustomer
  next: respond
respond:
  class: net.officefloor.cloud.database.example.RespondWithCustomer
```

`api/customers.POST.yml`:

```yaml
add:
  class: net.officefloor.cloud.database.example.AddCustomer
  next: respond
respond:
  class: net.officefloor.cloud.database.example.RespondWithCustomer
```

and `api/customers.GET.yml`:

```yaml
find:
  class: net.officefloor.cloud.database.example.FindCustomers
```

## Changing what is kept

Once the application is live, its tables are kept in AWS, and the code that is live keeps running while a release migrates them.
So a release only adds to the tables, and the code that is live must still run on what it adds:

* Add tables, columns and indexes. Never rename a table or column, and never change a column's type.
* Add a column allowing nulls and with no default, as DSQL refuses a column added with either. Read an empty value as its default, as a row kept before has none. `Customer` added `newsletter` after its first release:

```java
// Added after the first release, so a customer kept before has none
private Boolean newsletter;

public boolean isNewsletter() {
	return (this.newsletter != null) && this.newsletter;
}
```

* When a column must truly change, add the new column beside the old one, and read the old one while the new one is empty.
* Remove a table or column only in a later release, once a release whose code no longer maps it is live.
* Never change a migration once released. Write a new one.

## Seed data

The seed data is `seed/database/*.sql`, loaded after the migrations in the order of their names, each file whole or not at all. It only adds rows, never changes the tables. So `seed/database/1-customers.sql`:

```
-- Customers to try the application with. Ann has no newsletter, as if kept before it was added
INSERT INTO customer (id, name, email) VALUES ('00000000-0000-0000-0000-000000000001', 'Ann Lee', 'ann@example.com');
INSERT INTO customer (id, name, email, newsletter) VALUES ('00000000-0000-0000-0000-000000000002', 'Ben Ng', 'ben@example.com', true);
```

## Rules

* Add the database once. Keep every table in its one cluster.
* Make the tables only with migrations. Never let Hibernate make them.
* Each migration is one change: one change to the tables, such as a table, a column or an index, or changes to data only. Never two changes to the tables, nor one with data, as DSQL applies each migration whole or not at all, and refuses them.
* Never start or end a transaction in a migration, and give it no settings file of its own.
* Make each index with `CREATE INDEX ASYNC`, in a migration of its own.
* Give each entity a UUID id, made with `@GeneratedValue(strategy = GenerationType.UUID)`.
* Name each entity in `persistence.xml`, and keep `hibernate.hbm2ddl.auto` as `validate`.
* Query with JPA, naming the columns through the entities. Never `SELECT *`, as a column added later would then reach the code that is live.
* Keep the seed data in `seed/database` matching the migrations, and keep a row without each column added later, as Ann is, so its default is tried.

## Configuration

| Property | Is |
| --- | --- |
| `cluster` | The name of the cluster within the application. database by default. Rarely needed, as one cluster holds every table. |
| `pool.size` | Most connections each running copy of the back end holds. 2 by default, as each answers one request at a time. Rarely needed. |
