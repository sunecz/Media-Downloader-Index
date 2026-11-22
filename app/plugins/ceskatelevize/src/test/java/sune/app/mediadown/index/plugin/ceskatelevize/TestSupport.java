package sune.app.mediadown.index.plugin.ceskatelevize;

import java.util.Locale;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.Common;

final class TestSupport {

	private TestSupport() {
	}

	static String nfc(String text) {
		return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC);
	}

	static String nfkd(String text) {
		return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD);
	}

	static Normalizer normalizer() throws Exception {
		var constructor = Class.forName("sune.app.mediadown.index.normalization.DefaultNormalizer")
			.getDeclaredConstructor();
		constructor.setAccessible(true);
		return (Normalizer) constructor.newInstance();
	}

	static Common common() {
		return new Common() {

			@Override
			public Country getCountryByName(String name) {
				switch(nfc(name).toLowerCase(Locale.ROOT)) {
					case "usa": return new Country("US", "Spojené státy");
					case "česká republika": return new Country("CZ", "Česko");
					case "velká británie": return new Country("GB", "Spojené království");
					case "francie": return new Country("FR", "Francie");
					case "německo": return new Country("DE", "Německo");
					case "československo": return new Country("CSHH", "Československo");
					case "jugoslávie": return new Country("YUCS", "Jugoslávie");
					default: return new Country(Country.CODE_UNKNOWN, "Neznámá");
				}
			}

			@Override
			public Country getCountryByCode(String code) {
				// Deprecated codes are not known
				return switch(code) {
					case "CS", "YU" -> new Country(Country.CODE_UNKNOWN, "Neznámá");
					default -> new Country(code, code);
				};
			}

			@Override
			public Person getPerson(String identifier, String name) {
				return new Person(Person.keyOf(identifier, name), name);
			}

			@Override
			public Genre getGenre(String name) {
				return new Genre(Genre.slugOf(name), name);
			}
		};
	}
}
