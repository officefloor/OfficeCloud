package net.officefloor.cloud.cloudformation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests the {@link ContentSecurityPolicy} the front end and back end add to.
 *
 * @author Daniel Sagenschneider
 */
public class ContentSecurityPolicyTest {

	@Test
	public void strictByDefault() {
		assertEquals("default-src 'self'; base-uri 'self'; object-src 'none'; frame-ancestors 'none'; form-action 'self'",
				ContentSecurityPolicy.of(new CloudFormationTemplate()).getPolicy());
	}

	@Test
	public void addedDirectiveKeepsOwnOrigin() {
		ContentSecurityPolicy policy = ContentSecurityPolicy.of(new CloudFormationTemplate());
		policy.allow("img-src", "https://images.example.com");
		policy.allow("object-src", "https://media.example.com");
		String text = (String) policy.getPolicy();
		assertTrue(text.contains("img-src 'self' https://images.example.com"), text);
		assertTrue(text.contains("object-src https://media.example.com"), "Replaces 'none': " + text);
	}

	@Test
	public void backEndAddsCloudFormationValues() {
		ContentSecurityPolicy policy = ContentSecurityPolicy.of(new CloudFormationTemplate());
		Map<String, Object> bucket = CloudFormationTemplate.sub("https://${Bucket.RegionalDomainName}");
		policy.allow("connect-src", bucket);
		@SuppressWarnings("unchecked")
		List<Object> joined = (List<Object>) ((Map<String, Object>) policy.getPolicy()).get("Fn::Join");
		assertTrue(((List<?>) joined.get(1)).contains(bucket), joined.toString());
	}

	@Test
	public void oneSourceAtATime() {
		ContentSecurityPolicy policy = ContentSecurityPolicy.of(new CloudFormationTemplate());
		assertThrows(IllegalArgumentException.class, () -> policy.allow("img-src", "a.example.com; script-src *"));
		assertThrows(IllegalArgumentException.class, () -> policy.allow("IMG", "a.example.com"));
	}

	@Test
	public void sentWithFrontEnd() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		FrontDoor.of(template).defaultOrigin("FrontEnd", Map.of("DomainName", "files.example.com"),
				Map.of("ViewerProtocolPolicy", "redirect-to-https"));
		ContentSecurityPolicy.of(template).allow("img-src", "https://images.example.com");
		String json = template.toJson();
		// Sent by a CloudFront Function, as the Free plan has no custom headers policy
		assertTrue(json.contains("\"EventType\":\"viewer-response\""), json);
		assertTrue(json.contains("{\"Fn::GetAtt\":[\"SecurityHeaders\",\"FunctionARN\"]}"), json);
		assertFalse(json.contains("ResponseHeadersPolicy"), json);
		assertTrue(json.contains("img-src \\\\'self\\\\' https://images.example.com"), json);
		assertTrue(json.contains("headers['x-frame-options'] = { value: 'DENY' }"), json);
	}

	@Test
	public void frontEndPagesAreIndex() {
		CloudFormationTemplate template = new CloudFormationTemplate();
		FrontDoor.of(template).defaultOrigin("FrontEnd", Map.of("DomainName", "files.example.com"),
				Map.of("ViewerProtocolPolicy", "redirect-to-https"));
		String json = template.toJson();
		// As running locally does, since CloudFront asks the bucket only for files
		assertTrue(json.contains("\"EventType\":\"viewer-request\""), json);
		assertTrue(json.contains("{\"Fn::GetAtt\":[\"FrontEndPages\",\"FunctionARN\"]}"), json);
		assertTrue(FrontDoor.FRONT_END_PAGES_CODE.contains("request.uri = '/index.html'"));
	}

	@Test
	public void codeSendsThePolicyAsText() {
		// Nothing in the policy is run as code
		String code = (String) FrontDoor.securityHeadersCode("default-src 'self'; img-src a\\b");
		assertTrue(code.contains("{ value: 'default-src \\'self\\'; img-src a\\\\b' }"), code);
		assertTrue(code.contains("headers['strict-transport-security'] = { value: 'max-age=31536000; includeSubDomains' }"),
				code);
	}

}
