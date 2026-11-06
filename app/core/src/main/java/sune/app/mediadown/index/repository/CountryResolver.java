package sune.app.mediadown.index.repository;

import static sune.app.mediadown.index.db.Tables.COUNTRY;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.normalization.Normalizer;

/**
 * Resolves countries seeded by {@code R__countries.sql}, by name using the aliases, or by code.
 * The caller picks the method by what the value is known to be, since codes and names may clash
 * (e.g. {@code SR} is Suriname's code, but the Czech abbreviation of Slovakia).
 * Unrecognized values resolve to the unknown country ({@code ZZ}).
 */
@Component
public class CountryResolver {
	
	private static final Logger logger = LoggerFactory.getLogger(CountryResolver.class);
	
	private final DSLContext ctx;
	private final Normalizer normalizer;
	
	private volatile Countries countries;
	
	public CountryResolver(DSLContext ctx, Normalizer normalizer) {
		this.ctx = ctx;
		this.normalizer = normalizer;
	}
	
	private Countries load() {
		Map<String, Country> byCode = new HashMap<>();
		Map<String, Country> byAlias = new HashMap<>();
		Country unknown = null;
		
		for(var r : ctx.select(COUNTRY.CODE, COUNTRY.TITLE, COUNTRY.ALIASES).from(COUNTRY).fetch()) {
			Country country = new Country(r.value1(), r.value2());
			byCode.put(country.code(), country);
			
			if(country.isUnknown()) {
				unknown = country;
			}
			
			for(String alias : r.value3()) {
				byAlias.put(alias, country);
			}
		}
		
		if(unknown == null) {
			throw new IllegalStateException("Unknown country (" + Country.CODE_UNKNOWN + ") is not seeded");
		}
		
		return new Countries(byCode, byAlias, unknown);
	}
	
	private Countries countries() {
		Countries value;
		if((value = countries) == null) {
			synchronized(this) {
				if((value = countries) == null) {
					countries = value = load();
				}
			}
		}
		
		return value;
	}
	
	/** Normalizes a country name the same way as the aliases are stored. */
	public String key(String name) {
		String normalized = normalizer.normalizeCountryName(name);
		return normalized == null ? null : normalized.toLowerCase(Locale.ROOT);
	}
	
	/** Resolves a value known to be a country name. */
	public Country resolveByName(String name) {
		Countries value = countries();
		Country country = value.byAlias().get(key(name));
		
		if(country == null) {
			logger.warn("Unknown country name: '{}'", name);
			return value.unknown();
		}
		
		return country;
	}
	
	/** Resolves a value known to be an ISO 3166-1 alpha-2 or ISO 3166-3 code. */
	public Country resolveByCode(String code) {
		Countries value = countries();
		Country country = code == null ? null : value.byCode().get(code.strip().toUpperCase(Locale.ROOT));
		
		if(country == null) {
			logger.warn("Unknown country code: '{}'", code);
			return value.unknown();
		}
		
		return country;
	}
	
	private static record Countries(
		Map<String, Country> byCode,
		Map<String, Country> byAlias,
		Country unknown
	) {
	}
}
