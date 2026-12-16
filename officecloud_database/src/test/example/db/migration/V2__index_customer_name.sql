-- Finds customers by name. DSQL makes the index after the migration ends
CREATE INDEX ASYNC customer_name ON customer (name);
