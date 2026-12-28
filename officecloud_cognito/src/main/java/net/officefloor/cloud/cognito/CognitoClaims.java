package net.officefloor.cloud.cognito;

import java.util.Collections;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import tools.jackson.databind.JsonNode;

/**
 * <p>
 * Claims of a Cognito access token: the signed in user, with the email, name
 * and phone the user pool holds for them, such as those Google gave. Each may
 * be missing, as not every way of signing in gives it.
 * <p>
 * Inject into OfficeFloor functions to know who is signed in.
 *
 * @author Daniel Sagenschneider
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class CognitoClaims implements java.io.Serializable {

	private static final long serialVersionUID = 1L;

	/**
	 * Token use of an access token.
	 */
	public static final String ACCESS_TOKEN_USE = "access";

	@JsonProperty("sub")
	private String subject;

	@JsonProperty("username")
	private String username;

	@JsonProperty("iss")
	private String issuer;

	@JsonProperty("client_id")
	private String clientId;

	@JsonProperty("token_use")
	private String tokenUse;

	@JsonProperty("cognito:groups")
	private List<String> groups;

	@JsonProperty("exp")
	private Long expiresAt;

	@JsonProperty("email")
	private String email;

	@JsonProperty("email_verified")
	private boolean isEmailVerified;

	@JsonProperty("name")
	private String name;

	@JsonProperty("given_name")
	private String givenName;

	@JsonProperty("family_name")
	private String familyName;

	@JsonProperty("phone_number")
	private String phone;

	/**
	 * Default constructor for JSON.
	 */
	public CognitoClaims() {
	}

	/**
	 * Instantiate.
	 *
	 * @param subject  Unique identifier of the user.
	 * @param username User name.
	 * @param issuer   Issuer.
	 * @param clientId Client identifier.
	 * @param tokenUse Token use.
	 * @param groups   Groups of the user.
	 */
	public CognitoClaims(String subject, String username, String issuer, String clientId, String tokenUse,
			List<String> groups) {
		this.subject = subject;
		this.username = username;
		this.issuer = issuer;
		this.clientId = clientId;
		this.tokenUse = tokenUse;
		this.groups = groups;
	}

	/**
	 * Obtains when the token expires.
	 *
	 * @return Seconds since the epoch when the token expires, or
	 *         <code>null</code> if not given.
	 */
	public Long getExpiresAt() {
		return this.expiresAt;
	}

	/**
	 * Obtains the unique identifier of the user. It never changes, so use it to
	 * link the user to stored data.
	 *
	 * @return Unique identifier of the user.
	 */
	public String getSubject() {
		return this.subject;
	}

	/**
	 * Obtains the user name.
	 *
	 * @return User name.
	 */
	public String getUsername() {
		return this.username;
	}

	/**
	 * Obtains the issuer.
	 *
	 * @return Issuer.
	 */
	public String getIssuer() {
		return this.issuer;
	}

	/**
	 * Obtains the client identifier.
	 *
	 * @return Client identifier.
	 */
	public String getClientId() {
		return this.clientId;
	}

	/**
	 * Obtains the token use.
	 *
	 * @return Token use.
	 */
	public String getTokenUse() {
		return this.tokenUse;
	}

	/**
	 * Obtains the Cognito groups of the user. These are the user's roles.
	 *
	 * @return Groups of the user.
	 */
	public List<String> getGroups() {
		return (this.groups == null) ? Collections.emptyList() : Collections.unmodifiableList(this.groups);
	}

	/**
	 * Takes the person's details from the claims of their ID token, as the access
	 * token holds none.
	 *
	 * @param person Claims of the ID token.
	 */
	void setPerson(JsonNode person) {
		this.email = person.path("email").asString(null);
		this.isEmailVerified = Boolean.parseBoolean(person.path("email_verified").asString("false"));
		this.name = person.path("name").asString(null);
		this.givenName = person.path("given_name").asString(null);
		this.familyName = person.path("family_name").asString(null);
		this.phone = person.path("phone_number").asString(null);
	}

	/**
	 * Obtains the email. It is where the person says to write to them, and may
	 * be another's unless {@link #isEmailVerified()}, so never decide access by
	 * it.
	 *
	 * @return Email, or <code>null</code> if not known.
	 */
	public String getEmail() {
		return this.email;
	}

	/**
	 * Indicates if the user pool has confirmed the email is the person's. One a
	 * provider gave, such as Google, is not.
	 *
	 * @return <code>true</code> if confirmed.
	 */
	public boolean isEmailVerified() {
		return this.isEmailVerified;
	}

	/**
	 * Obtains the full name.
	 *
	 * @return Full name, or <code>null</code> if not known.
	 */
	public String getName() {
		if (this.name != null) {
			return this.name;
		}
		if (this.givenName == null) {
			return this.familyName;
		}
		return (this.familyName == null) ? this.givenName : this.givenName + " " + this.familyName;
	}

	/**
	 * Obtains the first name.
	 *
	 * @return First name, or <code>null</code> if not known.
	 */
	public String getGivenName() {
		return this.givenName;
	}

	/**
	 * Obtains the last name.
	 *
	 * @return Last name, or <code>null</code> if not known.
	 */
	public String getFamilyName() {
		return this.familyName;
	}

	/**
	 * Obtains the phone number, such as <code>+61400000000</code>.
	 *
	 * @return Phone number, or <code>null</code> if not known.
	 */
	public String getPhone() {
		return this.phone;
	}

	@Override
	public String toString() { // never the person's details
		return "CognitoClaims[" + this.username + ", groups=" + this.getGroups() + "]";
	}

}
