package net.officefloor.cloud.ses.test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An email received in AWS Emulator, read from its raw form. Handles what SES
 * sends: plain and multipart messages, base64, quoted printable and 8 bit
 * parts, and encoded words in headers.
 *
 * @author Daniel Sagenschneider
 */
public class ReceivedEmail {

	private static final Pattern ENCODED_WORD = Pattern.compile("=\\?([^?]+)\\?([BbQq])\\?([^?]*)\\?=");

	private final String raw;

	private final Map<String, String> headers;

	private String text;

	private String html;

	/**
	 * Instantiate by reading the raw message.
	 *
	 * @param raw Raw message, as received.
	 */
	public ReceivedEmail(String raw) {
		this.raw = raw;
		String[] split = splitHeaders(raw);
		this.headers = parseHeaders(split[0]);
		this.readPart(this.headers, split[1]);
	}

	/**
	 * Obtains a header, decoded.
	 *
	 * @param name Name, in any case.
	 * @return Value, or <code>null</code> if none.
	 */
	public String getHeader(String name) {
		String value = this.headers.get(name.toLowerCase(Locale.ROOT));
		return (value == null) ? null : decodeWords(value);
	}

	public String getFrom() {
		return this.getHeader("From");
	}

	public String getTo() {
		return this.getHeader("To");
	}

	public String getCc() {
		return this.getHeader("Cc");
	}

	public String getReplyTo() {
		return this.getHeader("Reply-To");
	}

	public String getSubject() {
		return this.getHeader("Subject");
	}

	/**
	 * Obtains the plain text body.
	 *
	 * @return Plain text body, or <code>null</code> if none.
	 */
	public String getText() {
		return this.text;
	}

	/**
	 * Obtains the HTML body.
	 *
	 * @return HTML body, or <code>null</code> if none.
	 */
	public String getHtml() {
		return this.html;
	}

	/**
	 * Obtains the raw message.
	 *
	 * @return Raw message.
	 */
	public String getRaw() {
		return this.raw;
	}

	private void readPart(Map<String, String> headers, String body) {
		String contentType = headers.getOrDefault("content-type", "text/plain");
		String type = contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
		if (type.startsWith("multipart/")) {
			String boundary = parameter(contentType, "boundary");
			if (boundary == null) {
				return;
			}
			for (String part : body.split("(?m)^--" + Pattern.quote(boundary) + "(--)?\\s*$")) {
				String trimmed = part.replaceFirst("^\\r?\\n", "");
				if (trimmed.isBlank()) {
					continue;
				}
				String[] split = splitHeaders(trimmed);
				this.readPart(parseHeaders(split[0]), split[1]);
			}
			return;
		}
		String charsetName = parameter(contentType, "charset");
		Charset charset = (charsetName == null) ? StandardCharsets.UTF_8 : Charset.forName(charsetName);
		String content = decodeBody(body, headers.getOrDefault("content-transfer-encoding", "7bit"), charset);
		if (type.equals("text/plain") && (this.text == null)) {
			this.text = content;
		} else if (type.equals("text/html") && (this.html == null)) {
			this.html = content;
		}
	}

	private static String[] splitHeaders(String message) {
		String normalised = message.replace("\r\n", "\n");
		int end = normalised.indexOf("\n\n");
		if (end < 0) {
			return new String[] { normalised, "" };
		}
		return new String[] { normalised.substring(0, end), normalised.substring(end + 2) };
	}

	private static Map<String, String> parseHeaders(String block) {
		Map<String, String> headers = new LinkedHashMap<>();
		List<String> lines = new ArrayList<>();
		for (String line : block.split("\n")) {
			if ((line.startsWith(" ") || line.startsWith("\t")) && !lines.isEmpty()) {
				lines.set(lines.size() - 1, lines.get(lines.size() - 1) + " " + line.trim());
			} else {
				lines.add(line);
			}
		}
		for (String line : lines) {
			int colon = line.indexOf(':');
			if (colon > 0) {
				headers.putIfAbsent(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
						line.substring(colon + 1).trim());
			}
		}
		return headers;
	}

	private static String parameter(String header, String name) {
		Matcher matcher = Pattern.compile("(?i)" + name + "=\"?([^\";]+)\"?").matcher(header);
		return matcher.find() ? matcher.group(1) : null;
	}

	private static String decodeBody(String body, String encoding, Charset charset) {
		String content = body.replaceFirst("\\n$", "");
		switch (encoding.trim().toLowerCase(Locale.ROOT)) {
		case "base64":
			return new String(Base64.getMimeDecoder().decode(content), charset);
		case "quoted-printable":
			return new String(quotedPrintable(content.replace("=\n", "")), charset);
		default:
			return content;
		}
	}

	private static byte[] quotedPrintable(String value) {
		java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
		byte[] input = value.getBytes(StandardCharsets.ISO_8859_1);
		for (int i = 0; i < input.length; i++) {
			if ((input[i] == '=') && (i + 2 < input.length)) {
				bytes.write(Integer.parseInt(new String(input, i + 1, 2, StandardCharsets.US_ASCII), 16));
				i += 2;
			} else {
				bytes.write(input[i]);
			}
		}
		return bytes.toByteArray();
	}

	private static String decodeWords(String value) {
		Matcher matcher = ENCODED_WORD.matcher(value);
		StringBuilder decoded = new StringBuilder();
		while (matcher.find()) {
			Charset charset = Charset.forName(matcher.group(1));
			String text = matcher.group(3);
			String word = matcher.group(2).equalsIgnoreCase("B") ? new String(Base64.getDecoder().decode(text), charset)
					: new String(quotedPrintable(text.replace('_', ' ')), charset);
			matcher.appendReplacement(decoded, Matcher.quoteReplacement(word));
		}
		matcher.appendTail(decoded);
		return decoded.toString().replaceAll("\\?=\\s+=\\?", "?==?");
	}

	@Override
	public String toString() {
		return "ReceivedEmail[****]";
	}

}
