# Key value store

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

%{snippet|id=store|file=src/test/java/net/officefloor/cloud/dynamodb/example/Application.java}

The whole of `Application.java` is then:

%{snippet|id=application|file=src/test/java/net/officefloor/cloud/dynamodb/example/Application.java}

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

%{snippet|id=order|file=src/test/java/net/officefloor/cloud/dynamodb/example/Order.java}

A step loading by the id in the path:

%{snippet|id=load|file=src/test/java/net/officefloor/cloud/dynamodb/example/LoadOrder.java}

A step saving:

%{snippet|id=save|file=src/test/java/net/officefloor/cloud/dynamodb/example/SaveOrder.java}

Their API paths, naming the application's own classes in place of these, `api/orders/{id}.GET.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/orders/{id}.GET.yml}

and `api/orders/{id}.PUT.yml`:

%{snippet|file=src/test/example/officefloor/rest/api/orders/{id}.PUT.yml}

## When the store is busy

Any call may throw `StoreBusyException` when the table's reads or writes a second are used up for the moment. Handle it once, in `app/src/main/resources/officefloor/escalation/net.officefloor.cloud.store.StoreBusyException.yml`:

%{snippet|file=src/test/example/officefloor/escalation/net.officefloor.cloud.store.StoreBusyException.yml}

answered by:

%{snippet|id=busy|file=src/test/java/net/officefloor/cloud/dynamodb/example/HandleStoreBusy.java}

## Changing what is kept

Once the application is live, its entries are kept in AWS, and every change after must still read them.
So an entry's shape, the form of its key and the names of its fields, is kept once released:

* Add fields, and keys of a new kind. Never rename or remove a field, never change the form of a key, and never change what a field holds, such as a total from dollars to cents.
* Read a field added later with its default, as an entry kept before it has none. `Order` added `delivery` after its first release, so reads it as `standard` when missing:

%{snippet|id=default|file=src/test/java/net/officefloor/cloud/dynamodb/example/Order.java}

* When a field must truly change, add the new field beside the old one, and read the old one while the new one is missing. Each entry then moves to the new field as it is saved again, so no data is moved all at once.

## Seed data

The seed data for a table is `seed/store/<table>.json`, each key with its fields, all text. So `seed/store/data.json`:

%{snippet|file=src/test/example/seed/store/data.json}

## Rules

* Add the store once, with the table `data`, and keep all the data the application keeps in the store in it. A second store would be offered to steps beside the first, which fails the build, and each table takes 5 of the 25 reads and writes a second DynamoDB gives free.
* Start each key with its kind, such as `order-1` or `customer-7`, so kinds of data never clash in the one table.
* The store finds entries only by key. It can not search or list. To list, such as a person's orders, keep an entry holding their keys, such as `orders-of-<person>`, and update it with `replace`.
* Every field is text. Turn numbers and dates into text and back in the class, as `Order` does.
* Any call may throw `StoreBusyException`, from `net.officefloor.cloud.store`, when the table is busy for the moment. Handle it once for the whole application, as below.
* Keep the seed data in `seed/store` up to date with the fields the application keeps. Never remove a field or key already released from it, so it shows the shape that is live, and keep an entry without each field added later, as `order-1` is, so its default is tried.
