# Database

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

%{snippet|id=database|file=src/test/java/net/officefloor/cloud/database/example/Application.java}

The whole of `Application.java` is then:

%{snippet|id=application|file=src/test/java/net/officefloor/cloud/database/example/Application.java}

Name every entity in `app/src/main/resources/META-INF/persistence.xml`, in the unit `app`, with Hibernate only checking the tables match, `validate`. Use `DatabaseJpaManagedObjectSource`, never Hibernate's own, as only it leaves the check to the release pipeline in AWS:

%{snippet|file=src/test/example/META-INF/persistence.xml}

## Entities

Each kind of data is an entity, kept in a table of its name. Give it a UUID id, made by Hibernate, as DSQL has no sequences:

%{snippet|id=customer|file=src/test/java/net/officefloor/cloud/database/example/Customer.java}

## Migrations

The tables come from the migrations in `app/src/main/resources/db/migration`, named `V<number>__<what>.sql`, applied in the order of their numbers.
The first makes the table, `V1__create_customer.sql`:

%{snippet|file=src/test/example/db/migration/V1__create_customer.sql}

An index is a migration of its own, made with `CREATE INDEX ASYNC`, `V2__index_customer_name.sql`:

%{snippet|file=src/test/example/db/migration/V2__index_customer_name.sql}

A field added later is a column added in a new migration, `V3__add_customer_newsletter.sql`:

%{snippet|file=src/test/example/db/migration/V3__add_customer_newsletter.sql}

## Using it

A step takes `EntityManager`, from `jakarta.persistence`, as a parameter.
What a request changes is saved when it ends, and nothing is saved if it fails.
Never call `getTransaction()`, as OfficeFloor starts and ends the transaction.

A step loading by the id in the path:

%{snippet|id=load|file=src/test/java/net/officefloor/cloud/database/example/LoadCustomer.java}

A step adding:

%{snippet|id=add|file=src/test/java/net/officefloor/cloud/database/example/AddCustomer.java}

A step searching, with a query naming its parameters, never text joined into it:

%{snippet|id=find|file=src/test/java/net/officefloor/cloud/database/example/FindCustomers.java}

Their API paths, naming the application's own classes in place of these, `api/customers/{id}.GET.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/customers/{id}.GET.yml}

`api/customers.POST.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/customers.POST.yml}

and `api/customers.GET.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/customers.GET.yml}

## Changing what is kept

Once the application is live, its tables are kept in AWS, and the code that is live keeps running while a release migrates them.
So a release only adds to the tables, and the code that is live must still run on what it adds:

* Add tables, columns and indexes. Never rename a table or column, and never change a column's type.
* Add a column allowing nulls and with no default, as DSQL refuses a column added with either. Read an empty value as its default, as a row kept before has none. `Customer` added `newsletter` after its first release:

%{snippet|id=default|file=src/test/java/net/officefloor/cloud/database/example/Customer.java}

* When a column must truly change, add the new column beside the old one, and read the old one while the new one is empty.
* Remove a table or column only in a later release, once a release whose code no longer maps it is live.
* Never change a migration once released. Write a new one.

## Seed data

The seed data is `seed/database/*.sql`, loaded after the migrations in the order of their names, each file whole or not at all. It only adds rows, never changes the tables. So `seed/database/1-customers.sql`:

%{snippet|file=src/test/example/seed/database/1-customers.sql}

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
