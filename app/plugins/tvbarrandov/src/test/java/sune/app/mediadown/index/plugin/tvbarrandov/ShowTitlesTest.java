package sune.app.mediadown.index.plugin.tvbarrandov;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.plugin.tvbarrandov.ShowTitles.Parsed;

class ShowTitlesTest {

	@Test
	void parsesTheShowTheNumberAndTheDetail() {
		assertEquals(new Parsed("Naše zprávy", 2026, 78, ""), ShowTitles.parse("Naše zprávy (2026/78)"));
		assertEquals(
			new Parsed("Vím, že nic nevím", 2026, 5, "Sara Sandeva a Anička Kadeřávková"),
			ShowTitles.parse("Vím, že nic nevím (2026/5) - Sara Sandeva a Anička Kadeřávková")
		);
		assertEquals(
			new Parsed("VIP svět", 2025, 248, "Kateřina Macháčková | Talkshow Tomáše Magnuska"),
			ShowTitles.parse("VIP svět (2025/248) Kateřina Macháčková | Talkshow Tomáše Magnuska")
		);
		assertEquals(
			new Parsed("VIP svět", 2025, 350, "Policie Delta | Marta Jandová"),
			ShowTitles.parse("VIP svět (2025/350)  | Policie Delta | Marta Jandová  |")
		);
	}

	@Test
	void keepsTheNumberOfTheShowItself() {
		assertEquals(new Parsed("Zločin (4)", 2025, 1, ""), ShowTitles.parse("Zločin (4) (2025/1)"));
	}

	@Test
	void ignoresVideosWithoutTheNumber() {
		assertNull(ShowTitles.parse("Noční show s Kubou Rybou"));
		assertNull(ShowTitles.parse("KYBERZLOČIN (Josef Klíma: Jak jsem přežil devadesátky)"));
		assertNull(ShowTitles.parse(null));
	}

	@Test
	void comparesShowsWithoutAccentsCaseAndPunctuation() {
		assertEquals(ShowTitles.key("Vím, že nic nevím"), ShowTitles.key("VIM ZE NIC NEVIM"));
		assertEquals(ShowTitles.key("Šťastná 7"), ShowTitles.key("Šťastná 7".toUpperCase()));
		assertEquals(ShowTitles.key("VIP svět"), ShowTitles.key(TestSupport.nfkd("VIP svět")));
		assertEquals("", ShowTitles.key(null));
	}

	@Test
	void doesNotMixAShowWithItsMagazine() {
		assertNotEquals(ShowTitles.key("VIP svět"), ShowTitles.key("VIP svět magazín"));
	}
}
