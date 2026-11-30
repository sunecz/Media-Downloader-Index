package sune.app.mediadown.index.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.JSON.JSONCollection;

class OpenGraphHydratorTest {

	private static final String PAGE = """
		<html><head>
		<title>Minutový manžel | PrimadomaTV</title>
		<meta property="og:title" content="Minutový manžel |  PrimadomaTV">
		<meta property="og:description" content="Cokoliv potřebujete opravit.">
		<meta property="og:image" content="https://img.example.com/a.png">
		<meta property="og:type" content="video.tv_show">
		<meta property="og:url" content="https://primadoma.tv/porad-98844-minutovy-manzel">
		</head><body></body></html>
		""";

	private static Normalizer normalizer() throws Exception {
		var constructor = Class.forName("sune.app.mediadown.index.normalization.DefaultNormalizer")
			.getDeclaredConstructor();
		constructor.setAccessible(true);
		return (Normalizer) constructor.newInstance();
	}

	private static OpenGraphHydrator hydrator() throws Exception {
		return new OpenGraphHydrator(
			normalizer(), Pattern.compile("\\s*\\|\\s*PrimadomaTV\\s*$"), Pattern.compile("/porad-(\\d+)-")
		) {

			@Override
			protected boolean isBoilerplate(String description) {
				return description.startsWith("Sledujte");
			}
		};
	}

	// The normalizer decomposes the text
	private static String nfkd(String text) {
		return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD);
	}

	private static TVSeries series(String uri) {
		TVSeries series = new TVSeries();
		series.uri(URI.create(uri));
		return series;
	}

	private static JSONCollection source(OpenGraphHydrator hydrator, Program program, String html) throws Exception {
		Document page = HTML.parse(html, program.uri());
		SourceData data = hydrator.source(program, page);
		assertEquals(OpenGraphHydrator.FORMAT, data.format());
		return JSON.read(data.json());
	}

	@Test
	void mapsTheTagsOfThePage() throws Exception {
		OpenGraphHydrator hydrator = hydrator();
		TVSeries series = series("https://primadoma.tv/porad-98844-minutovy-manzel");

		hydrator.map(series, source(hydrator, series, PAGE));

		assertEquals(nfkd("Minutový manžel"), series.title());
		assertEquals(nfkd("Cokoliv potřebujete opravit."), series.description());
		assertEquals(URI.create("https://img.example.com/a.png"), series.image());
		assertNull(series.availability());
		assertEquals("98844", series.extra().getString("ids.id"));
		assertEquals("porad-98844-minutovy-manzel", series.extra().getString("ids.slug"));
		assertEquals("video.tv_show", series.extra().getString("ogType"));
	}

	@Test
	void dropsBoilerplateDescription() throws Exception {
		OpenGraphHydrator hydrator = hydrator();
		TVSeries series = series("https://primadoma.tv/porad-1-a");

		hydrator.map(series, source(hydrator, series, """
			<meta property="og:title" content="A">
			<meta property="og:description" content="Sledujte nejnovější epizody">
			"""));

		assertEquals("A", series.title());
		assertNull(series.description());
	}

	@Test
	void usesTheSlugWhenThereIsNoId() throws Exception {
		OpenGraphHydrator hydrator = hydrator();
		TVSeries series = series("https://tv.example.com/porad/bozi-plan");

		hydrator.map(series, source(hydrator, series, "<meta property=\"og:title\" content=\"Boží plán\">"));

		assertEquals(nfkd("Boží plán"), series.title());
		assertNull(series.extra().getString("ids.id"));
		assertEquals("bozi-plan", series.extra().getString("ids.slug"));
		assertNull(series.extra().getString("ogType"));
	}

	@Test
	void remappingReplacesTheOwnedExtras() throws Exception {
		OpenGraphHydrator hydrator = hydrator();
		TVSeries series = series("https://tv.example.com/porad/bozi-plan");
		series.extra().set("ogType", "stale");

		hydrator.map(series, source(hydrator, series, "<meta property=\"og:title\" content=\"Boží plán\">"));

		assertNull(series.extra().getString("ogType"));
	}

	@Test
	void pageWithoutTitleFails() throws Exception {
		OpenGraphHydrator hydrator = hydrator();
		TVSeries series = series("https://tv.example.com/porad/x");

		assertThrows(
			MissingLinkedDataException.class,
			() -> hydrator.source(series, HTML.parse("<meta property=\"og:image\" content=\"https://a/b.png\">"))
		);
	}

	@Test
	void subclassCanProvideTheTitle() throws Exception {
		OpenGraphHydrator hydrator = new OpenGraphHydrator(normalizer(), null, null) {

			@Override
			protected void sourceExtra(Document page, JSONCollection data) {
				data.set(KEY_TITLE, page.title());
			}
		};
		TVSeries series = series("https://tv.example.com/x/videa");

		hydrator.map(series, source(hydrator, series, "<title>Autosalon Extra</title>"));

		assertEquals("Autosalon Extra", series.title());
	}
}
