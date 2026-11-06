package sune.app.mediadown.index.db.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class UidTest {
	
	// Expected values computed independently (Python hashlib + Crockford Base32)
	@Test
	void matchesKnownVectors() {
		assertEquals("a7wnj1zqc80rp7yr", Uid.of(Uid.KIND_PROGRAM, "iprima", "https://www.iprima.cz/filmy/tata-je-doma"));
		assertEquals("0sz15fh4y9epkpbk", Uid.of(Uid.KIND_PERSON, "iprima", "name:ferrell w."));
	}
	
	@Test
	void hasTheDatabaseFormat() {
		assertTrue(Uid.of(Uid.KIND_PROGRAM, "source", "key").matches("^[0-9a-z]{16}$"));
	}
	
	@Test
	void kindIsPartOfTheIdentity() {
		assertNotEquals(Uid.of(Uid.KIND_PROGRAM, "s", "k"), Uid.of(Uid.KIND_PERSON, "s", "k"));
	}
	
	@Test
	void encodesAllBitsInOrder() {
		assertEquals("0000000000000000", Uid.encode(new byte[10], 10));
		byte[] ones = new byte[10];
		java.util.Arrays.fill(ones, (byte) 0xff);
		assertEquals("zzzzzzzzzzzzzzzz", Uid.encode(ones, 10));
	}
}
