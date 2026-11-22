package sune.app.mediadown.index.plugin.ceskatelevize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static sune.app.mediadown.index.plugin.ceskatelevize.TestSupport.nfkd;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.util.JSON;

class CeskaTelevizeLinkedDataHydratorTest {

	private static final String BASE = "https://www.ceskatelevize.cz/porady/";

	private static CeskaTelevizeLinkedDataHydrator hydrator;

	@BeforeAll
	static void setUp() throws Exception {
		hydrator = new CeskaTelevizeLinkedDataHydrator(TestSupport.common(), TestSupport.normalizer());
	}

	/** As hydrate(), without the requests, the creators page is the fixture {@code <name>-creators}. */
	private static Program extract(String name, String slug, List<URI> requested) throws Exception {
		URI uri = URI.create(BASE + slug + "/");
		Document page = CreatorsPageTest.document(name);

		return hydrator.extract(uri, page, (creators) -> {
			requested.add(creators);
			return CreatorsPageTest.document(name + "-creators");
		});
	}

	private static Program extract(String name, String slug) throws Exception {
		return extract(name, slug, new ArrayList<>());
	}

	private static List<String> names(List<Person> people) {
		return people.stream().map(Person::name).toList();
	}

	private static List<String> keys(List<Person> people) {
		return people.stream().map(Person::key).toList();
	}

	private static List<String> codes(Program program) {
		return program.countries().stream().map(Country::code).toList();
	}

	private static List<String> genres(Program program) {
		return program.genres().stream().map(Genre::title).toList();
	}

	@Test
	void unplayableMovieWithCreatorsPage() throws Exception {
		List<URI> requested = new ArrayList<>();
		Movie movie = assertInstanceOf(Movie.class, extract("hrbac", "16699-hrbac", requested));

		assertEquals(List.of(URI.create(BASE + "16699-hrbac/tvurci/")), requested);
		assertEquals(nfkd("Hrbáč"), movie.title());
		assertTrue(movie.description().startsWith(nfkd("Dobrodružný francouzský film")));
		assertTrue(movie.image().toString().endsWith("/card/hrbac-1692106761842.jpg"));
		// Not the upload year of the linked data's dateCreated
		assertEquals(1959, movie.year());
		assertNull(movie.ageRating());
		assertEquals(Duration.ofSeconds(6035), movie.duration());
		assertEquals(OffsetDateTime.parse("2026-03-07T19:00:03Z"), movie.datePublished());
		assertEquals(List.of("FR", "IT"), codes(movie));
		assertEquals(List.of("Film", "Zahraniční film", "Romantický film", "Dobrodružný film"), genres(movie));

		// Only the creators page, the text's Edmond Beauchamp is not there
		assertEquals(List.of("actor", "scénář", "hudba", "kamera", "director"), List.copyOf(movie.credits().keySet()));
		assertEquals(
			List.of(
				"Jean Marais", "Bourvil", "Sabine Sesselmann", "Jean Le Poulain", "Hubert Noël",
				"Paulette Dubost", "Alexandre Rignault"
			),
			names(movie.actors())
		);
		assertEquals(List.of("André Hunebelle"), names(movie.directors()));
		assertEquals(List.of("Jean Halain", "Pierre Foucaud", "André Hunebelle"), names(movie.credits("scénář")));
		assertEquals(List.of("name:jean marais"), keys(movie.actors()).subList(0, 1));

		var extra = movie.extra();
		assertEquals(ProgramAvailability.UNAVAILABLE, movie.availability());
		assertFalse(extra.getBoolean("isPlayable", true));
		assertFalse(extra.has("availability"));
		assertEquals(nfkd("ČT nemá práva pro internet"), nfkd(extra.getString("playabilityError")));
		assertEquals("movie", extra.getString("showType"));
		assertEquals("16699", extra.getString("ids.id"));
		assertEquals("29838142003", extra.getString("ids.idec"));
		assertEquals("64882ed87af7a776bc0a23e9", extra.getString("ids.programmeId"));
		assertEquals(0, extra.getInt("playableEpisodeCount"));
		assertEquals("2026-03-14T19:04:51.000Z", extra.getString("expires"));
		assertEquals("[\"ST\",\"HD\"]", extra.getCollection("properties").toString(true));
		assertEquals("3947", extra.getString("genres.0.id"));

		String source = movie.sourceData().json();
		assertEquals(CeskaTelevizeLinkedDataHydrator.FORMAT, movie.sourceData().format());
		assertTrue(source.contains("\"jsonld\":"));
		assertTrue(source.contains("\"next\":"));
		assertTrue(source.contains("\"creatorsPage\":"));
		assertFalse(source.contains("resetCacheAt"));
		assertFalse(source.contains("homepageHero"));
		assertFalse(source.contains("__typename"));
		assertFalse(source.contains("fallbackDesktop"));
	}

	@Test
	void remappingTheSourceDataGivesTheSameProgram() throws Exception {
		Movie movie = (Movie) extract("hrbac", "16699-hrbac");
		Movie remapped = new Movie();
		hydrator.map(remapped, JSON.read(movie.sourceData().json()));

		assertEquals(movie.title(), remapped.title());
		assertEquals(movie.year(), remapped.year());
		assertEquals(movie.credits(), remapped.credits());
		assertEquals(movie.extra().toString(true), remapped.extra().toString(true));
		assertEquals(movie.availability(), remapped.availability());
	}

	@Test
	void playableMovieWithoutPeople() throws Exception {
		List<URI> requested = new ArrayList<>();
		Movie movie = assertInstanceOf(Movie.class, extract("mnaga-zdorp-on-stage", "10323345361-mnaga-zdorp-on-stage", requested));

		assertEquals(List.of(), requested);
		assertEquals(nfkd("Mňága & Žďorp On Stage"), movie.title());
		assertEquals(2010, movie.year());
		assertEquals(Duration.ofSeconds(3330), movie.duration());
		assertEquals(List.of("CZ"), codes(movie));
		assertEquals(ProgramAvailability.VOD, movie.availability());
		assertTrue(movie.extra().getBoolean("isPlayable", false));
		assertEquals(1, movie.extra().getInt("playableEpisodeCount"));
		assertEquals(Map.of(), movie.credits());
		assertFalse(movie.sourceData().json().contains("\"creatorsPage\":"));
	}

	@Test
	void creatorsTextWithoutCreatorsPage() throws Exception {
		Movie movie = (Movie) extract("mestecko", "1057836065-mestecko-aneb-slava-vitezum-cest-porazenym");

		assertEquals(15, movie.ageRating());
		assertEquals("[\"FEAR\",\"SEX\",\"SUBSTANCES\",\"LANGUAGE\"]", movie.extra().getCollection("labels").toString(true));
		// Kamera and Scénář a režie have no colon
		assertEquals(List.of("actor"), List.copyOf(movie.credits().keySet()));
		assertEquals(10, movie.actors().size());
		assertEquals(nfkd("V. Brabec"), nfkd(movie.actors().get(0).name()));
		assertEquals(nfkd("M. Študent"), nfkd(movie.actors().get(9).name()));

		Movie other = (Movie) extract("moje-prvni-noc", "1008580805-moje-prvni-noc-mi-primera-noche");
		assertEquals(1998, other.year());
		assertNull(other.datePublished());
		assertEquals(List.of("ES"), codes(other));
		assertEquals(List.of("actor", "scénář", "director"), List.copyOf(other.credits().keySet()));
		assertEquals(List.of("Miguel Albaladejo"), names(other.directors()));
		assertEquals(List.of("E. Lindoová", "M. Albaladejo"), names(other.credits("scénář")).stream().map(TestSupport::nfc).toList());
		assertTrue(other.image().toString().endsWith("/fallbackImages/card.jpg"));
	}

	@Test
	void seriesWithSeasonsAndCharacters() throws Exception {
		TVSeries series = assertInstanceOf(TVSeries.class, extract("vypravej", "10195164142-vypravej"));

		assertEquals(nfkd("Vyprávěj"), series.title());
		assertNull(series.year());
		// The group is not a season
		assertEquals(6, series.numberOfSeasons());
		assertNull(series.numberOfEpisodes());
		assertEquals(123, series.extra().getInt("playableEpisodeCount"));
		assertEquals(
			List.of("Matěj Hádek", "Branislav Holiček", "Jiří Novák", "Zdeněk Piškula"),
			names(series.actors()).subList(0, 4)
		);
		assertTrue(names(series.actors()).contains("Nela Boudová"));
		assertEquals(List.of("Biser A. Arichtev"), names(series.directors()));
		assertEquals(List.of("Roman Kopřivík"), names(series.credits("dramaturg")));
		assertEquals(List.of("Rudolf Merkner"), names(series.credits("vedoucí scenárista a vedoucí projektu")));
		assertEquals(List.of("Lada Macurová"), names(series.credits("dramaturgie čt")));
	}

	@Test
	void magazineWithoutSeasons() throws Exception {
		TVSeries series = assertInstanceOf(TVSeries.class, extract("byznys-ct24", "12026085531-byznys-ct24"));

		assertEquals(nfkd("Byznys ČT24"), series.title());
		assertEquals(nfkd("Hlavní ekonomický pořad zpravodajského programu ČT24."), series.description());
		assertNull(series.numberOfSeasons());
		assertEquals(List.of("Zpravodajství", "Ekonomické zpravodajství a publicistika"), genres(series));
		assertEquals("magazine", series.extra().getString("showType"));
		assertEquals(331, series.extra().getInt("playableEpisodeCount"));
		assertEquals(Map.of(), series.credits());
	}

	@Test
	void creatorsPageRolesAreKeptAsGiven() throws Exception {
		Movie movie = (Movie) extract("parezy", "17664132555-parezy");

		assertEquals(List.of("animace", "hudba", "director"), List.copyOf(movie.credits().keySet()));
		assertEquals(List.of("Julie Černá", "Lene Lekše", "Matouš Valchář"), names(movie.credits("animace")));
		assertEquals(List.of("Julie Černá", "Lene Lekše"), names(movie.directors()));
	}

	@Test
	void suffixedSlugsSeparateNamesakes() {
		Movie movie = new Movie();
		hydrator.map(movie, JSON.read("""
			{"next": {"title": "X", "showType": "movie"}, "creatorsPage": [{"heading": "Účinkují", "people": [
				{"name": "Jan Novák", "slug": "jan-novak-2"},
				{"name": "Jan Novák", "slug": "jan-novak"},
				{"name": "Eva Malá"}
			]}]}
			"""));

		assertEquals(List.of("id:jan-novak-2", "name:jan novák", "name:eva malá"), keys(movie.actors()));
	}

	@Test
	void deprecatedCountryCodesResolveByTheirTitles() {
		Movie movie = new Movie();
		hydrator.map(movie, JSON.read("""
			{"next": {"title": "X", "showType": "movie", "countriesOfOrigin": [
				{"id": "CS", "title": "Československo"},
				{"id": "YU", "title": "Jugoslávie"},
				{"id": "FR", "title": "Francie"}
			]}}
			"""));

		assertEquals(List.of("CSHH", "YUCS", "FR"), codes(movie));
	}

	@Test
	void typeFallsBackToTheShowType() throws Exception {
		URI uri = URI.create(BASE + "1-x/");
		String next = """
			<script id="__NEXT_DATA__" type="application/json">
			{"props": {"pageProps": {"data": {"programme": {"title": "X", "showType": "%s"}}}}}
			</script>
			""";

		assertInstanceOf(TVSeries.class, hydrator.extract(uri, HTML.parse(next.formatted("series")), (u) -> null));
		assertInstanceOf(Movie.class, hydrator.extract(uri, HTML.parse(next.formatted("movie")), (u) -> null));
		assertThrows(
			MissingLinkedDataException.class,
			() -> hydrator.extract(uri, HTML.parse("<html><body></body></html>"), (u) -> null)
		);
	}

	@Test
	void roles() {
		assertEquals("actor", CeskaTelevizeLinkedDataHydrator.role("Osoby a obsazení", "Honza Dvořák"));
		assertEquals("actor", CeskaTelevizeLinkedDataHydrator.role("Účinkují", null));
		assertEquals("director", CeskaTelevizeLinkedDataHydrator.role("Tvůrci filmu", "režie"));
		assertEquals("dramaturgie čt", CeskaTelevizeLinkedDataHydrator.role("Tvůrci seriálu", "dramaturgie ČT"));
		assertEquals("moderují", CeskaTelevizeLinkedDataHydrator.role("Moderují", null));
	}

	// 22. 11. 2026 13:00 in Prague
	private static final Clock NOW = Clock.fixed(Instant.parse("2026-11-22T12:00:00Z"), ZoneOffset.UTC);

	private static Program announced(boolean playable, String message, String expires) throws Exception {
		CeskaTelevizeLinkedDataHydrator clocked = new CeskaTelevizeLinkedDataHydrator(
			TestSupport.common(), TestSupport.normalizer(), NOW
		);
		String json = "{\"next\": {\"title\": \"X\", \"showType\": \"movie\", \"isPlayable\": " + playable
			+ (message != null ? ", \"playabilityError\": \"" + message + "\"" : "")
			+ (expires != null ? ", \"expires\": \"" + expires + "\"" : "")
			+ "}}";
		Movie movie = new Movie();
		clocked.map(movie, JSON.read(json));
		return movie;
	}

	@Test
	void announcedPlayabilityIsTheExpectedChange() throws Exception {
		assertEquals(
			OffsetDateTime.parse("2026-11-30T23:00:00Z").toInstant(),
			announced(false, "Video půjde přehrát od 1. 12. 00:00", null).expectedChangeAt().toInstant()
		);
	}

	@Test
	void expiryOfAPlayableProgramIsTheExpectedChange() throws Exception {
		OffsetDateTime expires = OffsetDateTime.parse("2026-11-25T10:00:00Z");

		assertEquals(expires.toInstant(), announced(true, null, "2026-11-25T10:00:00.000Z").expectedChangeAt().toInstant());
		assertEquals(
			expires.toInstant(),
			announced(true, "Video půjde přehrát od 1. 12. 00:00", "2026-11-25T10:00:00.000Z").expectedChangeAt().toInstant()
		);
		assertNull(announced(false, null, "2026-11-25T10:00:00.000Z").expectedChangeAt());
	}

	@Test
	void pastAnnouncementsAreNoExpectedChange() throws Exception {
		assertNull(announced(false, "Video půjde přehrát od 20. 11. 10:00", null).expectedChangeAt());
		assertNull(announced(true, null, "2026-11-01T10:00:00.000Z").expectedChangeAt());
		assertNull(announced(false, "ČT nemá práva pro internet", null).expectedChangeAt());
	}

	@Test
	void fixturesAnnounceNothing() throws Exception {
		assertNull(extract("hrbac", "16699-hrbac").expectedChangeAt());
	}
}
