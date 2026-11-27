package net.officefloor.cloud.database;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/**
 * Test entity using the column types an application commonly needs. The
 * identifier is a UUID, as DSQL suits UUIDs over sequences.
 *
 * @author Daniel Sagenschneider
 */
@Entity
public class Note {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private String text;

	private int count;

	private boolean done;

	@Column(precision = 10, scale = 2)
	private BigDecimal amount;

	private OffsetDateTime created;

	public Note() {
	}

	public Note(String text, int count, boolean done, BigDecimal amount, OffsetDateTime created) {
		this.text = text;
		this.count = count;
		this.done = done;
		this.amount = amount;
		this.created = created;
	}

	public UUID getId() {
		return this.id;
	}

	public String getText() {
		return this.text;
	}

	public int getCount() {
		return this.count;
	}

	public boolean isDone() {
		return this.done;
	}

	public BigDecimal getAmount() {
		return this.amount;
	}

	public OffsetDateTime getCreated() {
		return this.created;
	}

}
