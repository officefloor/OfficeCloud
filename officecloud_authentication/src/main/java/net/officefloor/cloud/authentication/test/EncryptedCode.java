package net.officefloor.cloud.authentication.test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.kms.KmsClient;

/**
 * <p>
 * Decrypts a code Cognito hands a custom email sender function: an AWS
 * Encryption SDK message (format version 2, algorithm suite
 * <code>0x0478</code>: AES 256 GCM, HKDF SHA 512, key commitment, no
 * signature), with its data key encrypted by KMS.
 * <p>
 * Used by tests to read the codes Cognito would email, so sign up, invitations
 * and password reset run end to end against AWS Emulator.
 *
 * @author Daniel Sagenschneider
 */
public class EncryptedCode {

	private static final int SUITE_ID = 0x0478;

	private static final int TAG_LENGTH = 16;

	private static final int IV_LENGTH = 12;

	private static final byte[] FRAME_LABEL = "AWSKMSEncryptionClient Frame".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] FINAL_FRAME_LABEL = "AWSKMSEncryptionClient Final Frame"
			.getBytes(StandardCharsets.US_ASCII);

	/**
	 * Decrypts the code.
	 *
	 * @param encrypted Encrypted code, in base64, as in the event's
	 *                  <code>request.code</code>.
	 * @param kms       {@link KmsClient} to decrypt the data key.
	 * @return Code.
	 */
	public static String decrypt(String encrypted, KmsClient kms) {
		try {
			return new String(decrypt(Base64.getDecoder().decode(encrypted), kms), StandardCharsets.UTF_8);
		} catch (RuntimeException ex) {
			throw ex;
		} catch (Exception ex) {
			throw new IllegalStateException("Unable to decrypt code", ex);
		}
	}

	private static byte[] decrypt(byte[] message, KmsClient kms) throws Exception {
		ByteBuffer in = ByteBuffer.wrap(message);

		// Header
		check(in.get() == 0x02, "Only message format version 2 is supported");
		check((in.getShort() & 0xffff) == SUITE_ID, "Only algorithm suite 0x0478 is supported");
		byte[] messageId = take(in, 32);
		Map<String, String> context = new LinkedHashMap<>();
		int aadLength = in.getShort() & 0xffff;
		if (aadLength > 0) {
			int pairs = in.getShort() & 0xffff;
			for (int i = 0; i < pairs; i++) {
				context.put(text(field(in)), text(field(in)));
			}
		}
		int keyCount = in.getShort() & 0xffff;
		byte[] dataKey = null;
		for (int i = 0; i < keyCount; i++) {
			String providerId = text(field(in));
			String providerInfo = text(field(in));
			byte[] encryptedKey = field(in);
			if ((dataKey == null) && "aws-kms".equals(providerId)) {
				dataKey = kms.decrypt((request) -> request.keyId(providerInfo)
						.ciphertextBlob(SdkBytes.fromByteArray(encryptedKey)).encryptionContext(context)).plaintext()
						.asByteArray();
			}
		}
		check(dataKey != null, "No KMS encrypted data key");
		check(in.get() == 0x02, "Only framed content is supported");
		int frameLength = in.getInt();
		byte[] commitment = take(in, 32);
		int headerEnd = in.position();
		byte[] headerTag = take(in, TAG_LENGTH);

		// Keys, checking the data key is the one committed to
		byte[] prk = hmac(messageId, dataKey);
		byte[] contentKey = expand(prk, concat(new byte[] { (byte) (SUITE_ID >> 8), (byte) SUITE_ID },
				"DERIVEKEY".getBytes(StandardCharsets.US_ASCII)), 32);
		byte[] expectedCommitment = expand(prk, "COMMITKEY".getBytes(StandardCharsets.US_ASCII), 32);
		check(MessageDigest.isEqual(commitment, expectedCommitment), "Key commitment does not match");
		SecretKeySpec key = new SecretKeySpec(contentKey, "AES");

		// Header is authentic
		gcm(key, new byte[IV_LENGTH], Arrays.copyOfRange(message, 0, headerEnd), headerTag);

		// Frames
		ByteBuffer plaintext = ByteBuffer.allocate(message.length);
		while (true) {
			int sequence = in.getInt();
			boolean isFinal = (sequence == 0xffffffff);
			if (isFinal) {
				sequence = in.getInt();
			}
			byte[] iv = take(in, IV_LENGTH);
			int length = isFinal ? in.getInt() : frameLength;
			byte[] ciphertext = take(in, length + TAG_LENGTH);
			byte[] aad = concat(messageId, isFinal ? FINAL_FRAME_LABEL : FRAME_LABEL,
					ByteBuffer.allocate(12).putInt(sequence).putLong(length).array());
			plaintext.put(gcm(key, iv, aad, ciphertext));
			if (isFinal) {
				break;
			}
		}
		return Arrays.copyOf(plaintext.array(), plaintext.position());
	}

	private static byte[] gcm(SecretKeySpec key, byte[] iv, byte[] aad, byte[] ciphertextAndTag) throws Exception {
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH * 8, iv));
		cipher.updateAAD(aad);
		return cipher.doFinal(ciphertextAndTag);
	}

	private static byte[] hmac(byte[] key, byte[] data) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA512");
		mac.init(new SecretKeySpec(key, "HmacSHA512"));
		return mac.doFinal(data);
	}

	private static byte[] expand(byte[] prk, byte[] info, int length) throws Exception {
		byte[] result = new byte[length];
		byte[] previous = new byte[0];
		int filled = 0;
		for (int i = 1; filled < length; i++) {
			previous = hmac(prk, concat(previous, info, new byte[] { (byte) i }));
			int count = Math.min(previous.length, length - filled);
			System.arraycopy(previous, 0, result, filled, count);
			filled += count;
		}
		return result;
	}

	private static byte[] concat(byte[]... parts) {
		int length = 0;
		for (byte[] part : parts) {
			length += part.length;
		}
		ByteBuffer buffer = ByteBuffer.allocate(length);
		for (byte[] part : parts) {
			buffer.put(part);
		}
		return buffer.array();
	}

	private static byte[] field(ByteBuffer in) {
		return take(in, in.getShort() & 0xffff);
	}

	private static byte[] take(ByteBuffer in, int length) {
		byte[] bytes = new byte[length];
		in.get(bytes);
		return bytes;
	}

	private static String text(byte[] bytes) {
		return new String(bytes, StandardCharsets.UTF_8);
	}

	private static void check(boolean isValid, String message) {
		if (!isValid) {
			throw new IllegalArgumentException(message);
		}
	}

	/**
	 * All access is static.
	 */
	private EncryptedCode() {
	}

}
