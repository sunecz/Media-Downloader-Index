package sune.app.mediadown.index.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PersonTest {

	@Test
	void keyOfIdentifier() {
		assertEquals("id:https://example.com/a", Person.keyOf(" https://example.com/a ", "Ignored"));
	}

	@Test
	void keyOfNameWithoutIdentifier() {
		assertEquals("name:ferrell w.", Person.keyOf(null, " FERRELL \t W. "));
		assertEquals("name:ferrell w.", Person.keyOf("  ", "Ferrell W."));
	}
}
