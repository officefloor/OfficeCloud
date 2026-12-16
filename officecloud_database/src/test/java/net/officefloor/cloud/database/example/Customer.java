package net.officefloor.cloud.database.example;

// START SNIPPET: customer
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

	// START SNIPPET: default
	// Added after the first release, so a customer kept before has none
	private Boolean newsletter;

	public boolean isNewsletter() {
		return (this.newsletter != null) && this.newsletter;
	}
	// END SNIPPET: default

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
// END SNIPPET: customer
