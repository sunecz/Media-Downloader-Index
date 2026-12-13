package sune.app.mediadown.index.db.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Stable public identifiers of entities.
 * <p>
 * A UID is the first 80 bits of SHA-256({@code kind + "\n" + source + "\n" + key}) encoded
 * as 16 lowercase Crockford Base32 characters. It is derived from stable values only, so it stays
 * the same after the database is rebuilt. Collisions are not handled, the unique constraint rejects them.
 */
public final class Uid {
	
	public static final String KIND_PROGRAM = "program";
	public static final String KIND_PERSON = "person";
	public static final String KIND_EPISODE = "episode";
	
	private static final char[] ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();
	private static final int NUM_BYTES = 10; // 80 bits
	
	private Uid() {
	}
	
	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch(NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex); // Always available
		}
	}
	
	static String encode(byte[] bytes, int length) {
		StringBuilder builder = new StringBuilder(length * 8 / 5);
		int buffer = 0, bits = 0;
		
		for(int i = 0; i < length; ++i) {
			buffer = (buffer << 8) | (bytes[i] & 0xff);
			bits += 8;
			
			while(bits >= 5) {
				bits -= 5;
				builder.append(ALPHABET[(buffer >>> bits) & 0x1f]);
			}
		}
		
		if(bits > 0) {
			builder.append(ALPHABET[(buffer << (5 - bits)) & 0x1f]);
		}
		
		return builder.toString();
	}
	
	public static String of(String kind, String source, String key) {
		String material = kind + "\n" + source + "\n" + key;
		byte[] hash = sha256().digest(material.getBytes(StandardCharsets.UTF_8));
		return encode(hash, NUM_BYTES);
	}
}
