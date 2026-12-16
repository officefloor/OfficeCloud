-- Added after the first release, allowing nulls and with no default, as DSQL requires
ALTER TABLE customer ADD COLUMN newsletter BOOLEAN;
