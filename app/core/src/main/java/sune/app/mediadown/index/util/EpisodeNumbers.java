package sune.app.mediadown.index.util;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Season and episode numbers in the texts of episodes, {@code null} if there are none. */
public final class EpisodeNumbers {
	
	private static final String WORD_EPISODE = "(?:díl|dil|epizóda|epizoda|diel|část|cast|časť)";
	private static final String WORD_SEASON = "(?:série|serie|séria|seria|sezóna|sezona|season|řada|rada)";
	
	private static final Pattern EPISODE_AFTER = Pattern.compile(
		"(?iu)(?<![\\p{L}\\d])(\\d{1,5})\\s*\\.?\\s*" + WORD_EPISODE + "(?![\\p{L}\\d])"
	);
	private static final Pattern EPISODE_BEFORE = Pattern.compile(
		"(?iu)(?<![\\p{L}\\d])" + WORD_EPISODE + "\\s+(\\d{1,5})(?![\\p{L}\\d.])"
	);
	private static final Pattern SEASON_AFTER = Pattern.compile(
		"(?iu)(?<![\\p{L}\\d])(\\d{1,3})\\s*\\.?\\s*" + WORD_SEASON + "(?![\\p{L}\\d])"
	);
	private static final Pattern SEASON_BEFORE = Pattern.compile(
		"(?iu)(?<![\\p{L}\\d])" + WORD_SEASON + "\\s+(\\d{1,3})(?![\\p{L}\\d.])"
	);
	// Capital letters only, so that words do not match
	private static final Pattern SEASON_ROMAN_AFTER = Pattern.compile(
		"(?iu)(?<![\\p{L}\\d])((?-i:[IVXLC]{1,6}))\\s*\\.?\\s*" + WORD_SEASON + "(?![\\p{L}\\d])"
	);
	private static final Pattern SEASON_ROMAN_BEFORE = Pattern.compile(
		"(?iu)(?<![\\p{L}\\d])" + WORD_SEASON + "\\s+((?-i:[IVXLC]{1,6}))(?![\\p{L}\\d.])"
	);
	private static final Map<Character, Integer> ROMAN = Map.of(
		'I', 1, 'V', 5, 'X', 10, 'L', 50, 'C', 100
	);
	private static final Pattern SEASON_EPISODE = Pattern.compile(
		"(?<![\\p{L}\\d])S(\\d{1,3})\\s*:?\\s*E(\\d{1,5})(?![\\p{L}\\d])"
	);
	
	private EpisodeNumbers() {
	}
	
	private static Integer first(Pattern pattern, String text) {
		if(text == null) {
			return null;
		}
		
		Matcher matcher = pattern.matcher(text);
		return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
	}
	
	/** @return the number in e.g. {@code "12. díl"}, {@code "Díl 12"}, {@code "12. epizóda"} */
	public static Integer number(String text) {
		Integer number = first(EPISODE_AFTER, text);
		return number != null ? number : first(EPISODE_BEFORE, text);
	}
	
	private static Integer roman(Pattern pattern, String text) {
		if(text == null) {
			return null;
		}
		
		Matcher matcher = pattern.matcher(text);
		
		if(!matcher.find()) {
			return null;
		}
		
		String roman = matcher.group(1);
		int sum = 0, previous = 0;
		
		for(int i = roman.length() - 1; i >= 0; --i) {
			int value = ROMAN.get(roman.charAt(i));
			sum += value < previous ? -value : value;
			previous = Math.max(previous, value);
		}
		
		return sum > 0 ? sum : null;
	}
	
	/**
	 * @return the number in e.g. {@code "3. série"}, {@code "Série 3"}, {@code "Sezóna 3"},
	 *         {@code "3. řada"}, also a roman one, e.g. {@code "III. řada"}
	 */
	public static Integer season(String text) {
		Integer season = first(SEASON_AFTER, text);
		
		if(season == null) {
			season = first(SEASON_BEFORE, text);
		}
		
		if(season == null) {
			season = roman(SEASON_ROMAN_AFTER, text);
		}
		
		return season != null ? season : roman(SEASON_ROMAN_BEFORE, text);
	}
	
	/** @return the season and the number in {@code "S1:E3"}, {@code "S1E3"}, {@code null} if not there */
	public static int[] seasonAndNumber(String text) {
		if(text == null) {
			return null;
		}
		
		Matcher matcher = SEASON_EPISODE.matcher(text);
		return matcher.find()
			? new int[] { Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)) }
			: null;
	}
}
