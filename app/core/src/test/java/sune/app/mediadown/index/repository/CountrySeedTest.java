package sune.app.mediadown.index.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** Checks the seed data in R__countries.sql that the database itself cannot enforce. */
class CountrySeedTest {
	
	private static final Pattern ROW = Pattern.compile("\\('([A-Z]+)', '((?:[^']|'')*)', ARRAY\\[(.*?)\\]::text\\[\\]\\)");
	private static final Pattern ALIAS = Pattern.compile("'((?:[^']|'')*)'");
	
	private static Map<String, List<String>> rows() throws Exception {
		try(InputStream stream = CountrySeedTest.class.getResourceAsStream("/db/migration/R__countries.sql")) {
			String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
			Map<String, List<String>> rows = new HashMap<>();
			Matcher matcher = ROW.matcher(sql);
			
			while(matcher.find()) {
				rows.put(matcher.group(1), ALIAS.matcher(matcher.group(3)).results()
					.map((m) -> m.group(1).replace("''", "'"))
					.toList());
			}
			
			return rows;
		}
	}
	
	// The same as CountryResolver.key with DefaultNormalizer
	private static String normalize(String name) {
		return Normalizer.normalize(name, Normalizer.Form.NFKD)
			.replaceAll("(?u)\\p{M}", "").strip().toLowerCase(Locale.ROOT);
	}
	
	@Test
	void containsCurrentFormerAndUnknownCountries() throws Exception {
		Map<String, List<String>> rows = rows();
		assertTrue(rows.size() > 250, "Too few countries: " + rows.size());
		
		for(String code : List.of("CZ", "SK", "US", "GB", "CSHH", "SUHH", "DDDE", "YUCS", "ZZ")) {
			assertTrue(rows.containsKey(code), "Missing " + code);
		}
	}
	
	@Test
	void eachAliasBelongsToOneCountryOnly() throws Exception {
		Map<String, String> owners = new HashMap<>();
		
		rows().forEach((code, aliases) -> aliases.forEach((alias) -> {
			String other = owners.put(alias, code);
			assertTrue(other == null, "Alias '" + alias + "' of both " + other + " and " + code);
		}));
	}
	
	@Test
	void aliasesAreNormalized() throws Exception {
		rows().forEach((code, aliases) -> aliases.forEach((alias) -> {
			assertEquals(normalize(alias), alias, "Alias of " + code + " is not normalized");
		}));
	}
}
