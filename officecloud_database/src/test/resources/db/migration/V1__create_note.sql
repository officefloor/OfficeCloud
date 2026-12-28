-- The note, as its entity maps it
CREATE TABLE note (
	id UUID PRIMARY KEY,
	text VARCHAR(255),
	count INTEGER NOT NULL,
	done BOOLEAN NOT NULL,
	amount NUMERIC(10, 2),
	created TIMESTAMP(6) WITH TIME ZONE
);
