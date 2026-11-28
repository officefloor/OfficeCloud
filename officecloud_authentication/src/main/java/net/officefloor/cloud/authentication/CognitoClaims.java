package net.officefloor.cloud.authentication;

import java.util.Collections;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * <p>
 * Claims of a Cognito access token: the signed in user.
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

	@Override
	public String toString() {
		return "CognitoClaims[" + this.username + ", groups=" + this.getGroups() + "]";
	}

}
