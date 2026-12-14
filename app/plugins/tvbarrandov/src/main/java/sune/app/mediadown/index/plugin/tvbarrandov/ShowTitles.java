package sune.app.mediadown.index.plugin.tvbarrandov;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits the titles of the channel's videos, e.g. {@code Vím, že nic nevím (2026/5) - Sara Sandeva a Anička}. */
final class ShowTitles {

	// The show, the year and the number in the year, then the guests or the topic
	private static final Pattern TITLE = Pattern.compile("^(.+?)\\s*\\((\\d{4})/(\\d{1,5})\\)\\s*(?:[-–:|]\\s*)?(.*)$");
	private static final Pattern MARKS = Pattern.compile("\\p{M}+");
	private static final Pattern NOT_ALNUM = Pattern.compile("[^\\p{L}\\p{N}]+");
	private static final Pattern TAIL = Pattern.compile("[\\s|]+$");

	private ShowTitles() {
	}

	/** @param detail the text after the number, empty if none */
	record Parsed(String show, int year, int number, String detail) {
	}

	/** @return the parts, {@code null} for a video that is not an episode of a show */
	static Parsed parse(String title) {
		if(title == null) {
			return null;
		}

		Matcher matcher = TITLE.matcher(title.strip());

		if(!matcher.matches()) {
			return null;
		}

		return new Parsed(
			matcher.group(1).strip(),
			Integer.parseInt(matcher.group(2)),
			Integer.parseInt(matcher.group(3)),
			TAIL.matcher(matcher.group(4)).replaceFirst("").strip()
		);
	}

	/** @return the text to compare the shows by: no accents, case or punctuation */
	static String key(String text) {
		if(text == null) {
			return "";
		}

		String plain = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKD)).replaceAll("");
		return NOT_ALNUM.matcher(plain.toLowerCase(Locale.ROOT)).replaceAll("");
	}
}
