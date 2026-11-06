package sune.app.mediadown.index.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class GenreTest {
	
	@Test
	void slugOf() {
		assertEquals("komedie", Genre.slugOf("Komedie"));
		assertEquals("sci-fi-fantasy", Genre.slugOf(" Sci-fi \t Fantasy "));
	}
}
