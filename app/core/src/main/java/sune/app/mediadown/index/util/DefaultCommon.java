package sune.app.mediadown.index.util;

import org.springframework.stereotype.Component;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.repository.CountryResolver;

@Component("common")
public final class DefaultCommon implements Common {
	
	private final CountryResolver countryResolver;
	private final Normalizer normalizer;
	
	DefaultCommon(CountryResolver countryResolver, Normalizer normalizer) {
		this.countryResolver = countryResolver;
		this.normalizer = normalizer;
	}
	
	@Override
	public Country getCountryByName(String name) {
		return countryResolver.resolveByName(name);
	}
	
	@Override
	public Country getCountryByCode(String code) {
		return countryResolver.resolveByCode(code);
	}
	
	@Override
	public Country getCountry(String code, String name) {
		return countryResolver.resolve(code, name);
	}
	
	@Override
	public Person getPerson(String identifier, String name) {
		String key = Person.keyOf(identifier, normalizer.normalizePersonName(name));
		return new Person(key, normalizer.normalizeText(name));
	}
	
	@Override
	public Genre getGenre(String name) {
		String slug = Genre.slugOf(normalizer.normalizeGenreName(name));
		return new Genre(slug, normalizer.normalizeText(name));
	}
}
