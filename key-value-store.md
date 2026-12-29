# Key value store

> **When to use it.** The application keeps data between requests, such as orders, bookings or settings, and finds each by a key it knows, such as an order's id. Keep data that is searched, listed or joined in the database.
>
> This is the guide an AI reads of `key-value-store` through OfficeBuild's MCP server, so it speaks to the AI. The person is whoever the application is for.

Keeps the application's data in Amazon DynamoDB.
Each entry is found by its key, such as `order-1`, and holds fields of text, such as `{"status": "paid", "total": "12.50"}`.
An entry may expire, after which it is treated as gone.

Steps use `KeyValueStore`, from `net.officefloor.cloud.store`, never DynamoDB itself.

## Adding it

Add the dependency to `app/pom.xml`, without a version, as the platform names it:

```xml
<dependency>
	<groupId>net.officefloor.cloud</groupId>
	<artifactId>officecloud_dynamodb</artifactId>
</dependency>
```

Then add the store to `extend` in `Application.java`, once, with its table `data`:

```java
OfficeArchitect office = context.getOfficeArchitect();

// Keeps all the application's data, in one table
OfficeManagedObjectSource store = office.addOfficeManagedObjectSource("STORE",
		KeyValueStoreManagedObjectSource.class.getName());
store.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_TABLE, "data");
store.addOfficeManagedObject("STORE", ManagedObjectScope.THREAD);
```

The whole of `Application.java` is then:

```java
import net.officefloor.cloud.dynamodb.KeyValueStoreManagedObjectSource;
import net.officefloor.compile.spi.office.OfficeArchitect;
import net.officefloor.compile.spi.office.OfficeManagedObjectSource;
import net.officefloor.frame.api.source.ServiceContext;
import net.officefloor.frame.internal.structure.ManagedObjectScope;
import net.officefloor.woof.WoofContext;
import net.officefloor.woof.WoofExtensionService;
import net.officefloor.woof.WoofExtensionServiceFactory;

/**
 * The application's back end, keeping its data.
 */
public class Application implements WoofExtensionServiceFactory, WoofExtensionService {

	@Override
	public WoofExtensionService createService(ServiceContext context) throws Throwable {
		return this;
	}

	@Override
	public void extend(WoofContext context) throws Exception {
		OfficeArchitect office = context.getOfficeArchitect();

		// Keeps all the application's data, in one table
		OfficeManagedObjectSource store = office.addOfficeManagedObjectSource("STORE",
				KeyValueStoreManagedObjectSource.class.getName());
		store.addProperty(KeyValueStoreManagedObjectSource.PROPERTY_TABLE, "data");
		store.addOfficeManagedObject("STORE", ManagedObjectScope.THREAD);
	}

}
```

## Using it

A step takes `KeyValueStore` as a parameter.

| Method | Does |
| --- | --- |
| `get(key)` | The entry's fields, or empty if there is none |
| `put(key, values, expiresAt)` | Keeps the entry, replacing any with the key |
| `putIfAbsent(key, values, expiresAt)` | Keeps the entry only if there is none, answering `false` if one exists, so two requests never both make it |
| `replace(key, values, expiresAt)` | Replaces the entry only if it still exists, answering `false` if it is gone |
| `delete(key)` | Removes the entry |

`expiresAt` is when the entry expires, or `null` to keep it until deleted.

Keep each kind of data as a class that turns itself into fields and back:

```java
import java.util.Map;

/**
 * An order, kept as text fields.
 */
public class Order {

	/**
	 * Delivery of an order kept before <code>delivery</code> was added.
	 */
	public static final String DEFAULT_DELIVERY = "standard";

	public String status;

	public String total;

	public String delivery = DEFAULT_DELIVERY;

	public static Order from(Map<String, String> values) {
		Order order = new Order();
		order.status = values.get("status");
		order.total = values.get("total");
		// Added after the first release, so an order kept before has none
		order.delivery = values.getOrDefault("delivery", DEFAULT_DELIVERY);
		return order;
	}

	public Map<String, String> toValues() {
		return Map.of("status", this.status, "total", this.total, "delivery", this.delivery);
	}
}
```

A step loading by the id in the path:

```java
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.plugin.variable.Out;
import net.officefloor.web.HttpPathParameter;

/**
 * Loads an order by its id.
 */
public class LoadOrder {

	public void load(@HttpPathParameter("id") String id, KeyValueStore store, Out<Order> orderOut)
			throws OrderNotFoundException {
		Order order = store.get("order-" + id).map(Order::from).orElseThrow(OrderNotFoundException::new);
		orderOut.set(order);
	}
}
```

A step saving:

```java
import net.officefloor.cloud.store.KeyValueStore;
import net.officefloor.plugin.variable.Val;
import net.officefloor.web.HttpPathParameter;

/**
 * Saves an order, replacing what was kept.
 */
public class SaveOrder {

	public void save(@HttpPathParameter("id") String id, @Val Order order, KeyValueStore store) {
		store.put("order-" + id, order.toValues(), null); // null: kept until deleted
	}
}
```

Their API paths, naming the application's own classes in place of these, `api/orders/{id}.GET.yml`:

```yaml
load:
  class: net.officefloor.cloud.dynamodb.example.LoadOrder
  next: respond
respond:
  class: net.officefloor.cloud.dynamodb.example.RespondWithOrder
```

and `api/orders/{id}.PUT.yml`:

```yaml
apply:
  class: net.officefloor.cloud.dynamodb.example.ApplyOrder
  next: save
save:
  class: net.officefloor.cloud.dynamodb.example.SaveOrder
  next: respond
respond:
  class: net.officefloor.cloud.dynamodb.example.RespondWithOrder
```

## When the store is busy

Any call may throw `StoreBusyException` when the table's reads or writes a second are used up for the moment. Handle it once, in `app/src/main/resources/officefloor/escalation/net.officefloor.cloud.store.StoreBusyException.yml`:

```yaml
handle:
  class: net.officefloor.cloud.dynamodb.example.HandleStoreBusy
```

answered by:

```java
import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers 503 while the store is busy, so the page asks to try again shortly.
 */
public class HandleStoreBusy {

	public void handle(ServerHttpConnection connection) {
		connection.getResponse().setStatus(HttpStatus.SERVICE_UNAVAILABLE);
	}
}
```

## Changing what is kept

Once the application is live, its entries are kept in AWS, and every change after must still read them.
So an entry's shape, the form of its key and the names of its fields, is kept once released:

* Add fields, and keys of a new kind. Never rename or remove a field, never change the form of a key, and never change what a field holds, such as a total from dollars to cents.
* Read a field added later with its default, as an entry kept before it has none. `Order` added `delivery` after its first release, so reads it as `standard` when missing:

```java
// Added after the first release, so an order kept before has none
order.delivery = values.getOrDefault("delivery", DEFAULT_DELIVERY);
```

* When a field must truly change, add the new field beside the old one, and read the old one while the new one is missing. Each entry then moves to the new field as it is saved again, so no data is moved all at once.

## Seed data

The seed data for a table is `seed/store/<table>.json`, each key with its fields, all text. So `seed/store/data.json`:

```json
{
	"order-1": { "status": "paid", "total": "12.50" },
	"order-2": { "status": "sent", "total": "40.00", "delivery": "express" }
}
```

## Rules

* Add the store once, with the table `data`, and keep all the data the application keeps in the store in it. A second store would be offered to steps beside the first, which fails the build, and each table takes 5 of the 25 reads and writes a second DynamoDB gives free.
* Start each key with its kind, such as `order-1` or `customer-7`, so kinds of data never clash in the one table.
* The store finds entries only by key. It can not search or list. To list, such as a person's orders, keep an entry holding their keys, such as `orders-of-<person>`, and update it with `replace`.
* Every field is text. Turn numbers and dates into text and back in the class, as `Order` does.
* Any call may throw `StoreBusyException`, from `net.officefloor.cloud.store`, when the table is busy for the moment. Handle it once for the whole application, as below.
* Keep the seed data in `seed/store` up to date with the fields the application keeps. Never remove a field or key already released from it, so it shows the shape that is live, and keep an entry without each field added later, as `order-1` is, so its default is tried.

## Configuration

| Property | Is |
| --- | --- |
| `table` | The table the entries are kept in: data. Required. Add the store once, so all the application's data is in this one table. |
| `read.capacity` | Reads a second the table allows. 5 by default, inside DynamoDB's free allowance of 25 for all tables together. Change only when the person agrees, as more may cost money. |
| `write.capacity` | Writes a second the table allows. 5 by default, inside DynamoDB's free allowance of 25 for all tables together. Change only when the person agrees, as more may cost money. |
