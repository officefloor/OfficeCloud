-- DSQL makes an index after the migration ends
CREATE INDEX ASYNC note_created ON note (created);
