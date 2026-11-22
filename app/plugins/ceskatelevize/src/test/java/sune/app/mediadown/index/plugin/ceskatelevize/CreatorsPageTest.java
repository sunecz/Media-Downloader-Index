package sune.app.mediadown.index.plugin.ceskatelevize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.plugin.ceskatelevize.CreatorsPage.Person;
import sune.app.mediadown.index.plugin.ceskatelevize.CreatorsPage.Row;

class CreatorsPageTest {

	static Document document(String name) throws Exception {
		try(InputStream stream = CreatorsPageTest.class.getResourceAsStream(name + ".html")) {
			return HTML.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	@Test
	void parsesCastAndCrew() throws Exception {
		List<Row> rows = CreatorsPage.parse(document("hrbac-creators"));

		assertEquals(11, rows.size());
		assertEquals(new Row("Účinkují", null, List.of(new Person("Jean Marais", "jean-marais"))), rows.get(0));
		assertEquals(new Row("Účinkují", null, List.of(new Person("Bourvil", "bourvil"))), rows.get(1));
		assertEquals(new Row("Účinkují", null, List.of(new Person("Alexandre Rignault", "alexandre-rignault"))), rows.get(6));
		assertEquals(
			new Row("Tvůrci filmu", "scénář", List.of(
				new Person("Jean Halain", "jean-halain"),
				new Person("Pierre Foucaud", "pierre-foucaud"),
				new Person("André Hunebelle", "andre-hunebelle")
			)),
			rows.get(7)
		);
		assertEquals(new Row("Tvůrci filmu", "režie", List.of(new Person("André Hunebelle", "andre-hunebelle"))), rows.get(10));
	}

	@Test
	void parsesCharactersAndUnlinkedPeople() throws Exception {
		List<Row> rows = CreatorsPage.parse(document("vypravej-creators"));

		Row first = rows.get(0);
		assertEquals("Osoby a obsazení", first.heading());
		assertEquals("Honza Dvořák", first.label());
		assertEquals(
			List.of("Matěj Hádek", "Branislav Holiček", "Jiří Novák", "Zdeněk Piškula"),
			first.people().stream().map(Person::name).toList()
		);

		Row scriptEditorRow = rows.stream().filter((r) -> "dramaturg".equals(r.label())).findFirst().orElseThrow();
		assertEquals(List.of(new Person("Roman Kopřivík", null)), scriptEditorRow.people());
	}

	@Test
	void pageWithoutCreatorsHasNoRows() {
		assertEquals(List.of(), CreatorsPage.parse(HTML.parse("<html><body><p>Nic</p></body></html>")));
	}

	@Test
	void plainNamesAreSplit() {
		List<Row> rows = CreatorsPage.parse(HTML.parse("""
			<div id="tvurciporadu"><h3>Tvůrci</h3><ul>
			<li>hudba: Jan Novák, Petr Svoboda a Eva Malá</li>
			<li>kamera: <a href="//www.ceskatelevize.cz/lide/jan-novak-2/">Jan Novák</a>, Karel Dvořák</li>
			</ul></div>
			"""));

		assertEquals(
			List.of(new Person("Jan Novák", null), new Person("Petr Svoboda", null), new Person("Eva Malá", null)),
			rows.get(0).people()
		);
		assertEquals(
			List.of(new Person("Jan Novák", "jan-novak-2"), new Person("Karel Dvořák", null)),
			rows.get(1).people()
		);
		assertNull(CreatorsPage.parse(HTML.parse(
			"<div id=\"tvurciporadu\"><h3>Účinkují</h3><ul><li>Jan Novák</li></ul></div>"
		)).get(0).label());
	}
}
