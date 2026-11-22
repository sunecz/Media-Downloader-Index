package sune.app.mediadown.index.plugin.ceskatelevize;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class CreatorsTextParserTest {

	private static Map<String, List<String>> credits(Object... rolesAndNames) {
		Map<String, List<String>> credits = new LinkedHashMap<>();

		for(int i = 0; i < rolesAndNames.length; i += 2) {
			@SuppressWarnings("unchecked")
			List<String> names = (List<String>) rolesAndNames[i + 1];
			credits.put((String) rolesAndNames[i], names);
		}

		return credits;
	}

	@Test
	void parsesLabelledSentences() {
		assertEquals(
			credits(
				"director", List.of("André Hunebelle"),
				"scénář", List.of("André Hunebelle", "Jean Halain", "Pierre Foucaud"),
				"actor", List.of("Jean Marais", "Bourvil", "Sabine Sesselmann", "Edmond Beauchamp")
			),
			CreatorsTextParser.parse(
				"Režie: André Hunebelle. Scénář: André Hunebelle, Jean Halain, Pierre Foucaud. "
					+ "Hrají: Jean Marais, Bourvil, Sabine Sesselmann, Edmond Beauchamp a další."
			)
		);
	}

	@Test
	void keepsInitialsAndSplitsOnConjunction() {
		assertEquals(
			credits(
				"actor", List.of("L. Watlingová", "J. Martinez", "C. Fuentes", "M. Fuentesová", "E. Gutierrez Caba"),
				"scénář", List.of("E. Lindoová", "M. Albaladejo"),
				"director", List.of("Miguel Albaladejo")
			),
			CreatorsTextParser.parse(
				"Hrají: L. Watlingová, J. Martinez, C. Fuentes, M. Fuentesová, E. Gutierrez Caba a další. "
					+ "Scénář: E. Lindoová a M. Albaladejo. Režie: Miguel Albaladejo."
			)
		);
		assertEquals(
			credits("director", List.of("Biser A. Arichtev"), "scénář", List.of("Rudolf Merkner")),
			CreatorsTextParser.parse("Režie: Biser A. Arichtev. Scénář: Rudolf Merkner.")
		);
	}

	@Test
	void skipsUnlabelledSentences() {
		assertEquals(
			credits("actor", List.of("O. Antonutti", "S. Aziz", "H. Zubida")),
			CreatorsTextParser.parse(
				"Hrají: O. Antonutti, S. Aziz, H. Zubida a další. Vypravěč v českém znění V. Ráž. "
					+ "Hudební spolupráce E. Morricone. Scénář a režie Ermanno Olmi."
			)
		);
		assertEquals(
			credits("actor", List.of("D. van der Groenová", "A. Petersenová")),
			CreatorsTextParser.parse("Hrají: D. van der Groenová, A. Petersenová a další. Režie Lieven Debrauwer.")
		);
		assertEquals(Map.of(), CreatorsTextParser.parse("Pořad o vaření. Moderuje Jan Novák."));
		assertEquals(Map.of(), CreatorsTextParser.parse(null));
	}

	@Test
	void ignoresLabelsInsideSentences() {
		assertEquals(
			credits("actor", List.of("G. Geyerová", "A. Ananišnov")),
			CreatorsTextParser.parse("Hrají: G. Geyerová a A. Ananišnov. Film o tom, co je Režie: nic.")
		);
	}

	@Test
	void skipsNamesOfTooManyWords() {
		assertEquals(
			credits("actor", List.of("Jan Novák")),
			CreatorsTextParser.parse("Hrají: Jan Novák, Někdo kdo tu má velmi dlouhé jméno bez tečky")
		);
	}
}
