package sune.app.mediadown.index.plugin.ceskatelevize;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the free-text creators, e.g. {@code Režie: A. Scénář: B, C. Hrají: D, E a další.}. Only
 * the known labels followed by a colon are recognized, anything else is skipped.
 */
final class CreatorsTextParser {

	private static final Map<String, String> ROLES = Map.of(
		"Hrají", CeskaTelevizeLinkedDataHydrator.ROLE_ACTOR,
		"Hraje", CeskaTelevizeLinkedDataHydrator.ROLE_ACTOR,
		"Účinkují", CeskaTelevizeLinkedDataHydrator.ROLE_ACTOR,
		"Režie", CeskaTelevizeLinkedDataHydrator.ROLE_DIRECTOR,
		"Scénář", "scénář",
		"Kamera", "kamera",
		"Hudba", "hudba"
	);

	private static final Pattern LABEL = Pattern.compile(
		"(?<![\\p{L}\\p{M}])(" + String.join("|", ROLES.keySet()) + ")\\s*:"
	);
	// A dot after a word of at least two letters, not after an initial
	private static final Pattern SENTENCE_END = Pattern.compile(
		"(?<=[\\p{L}\\p{M}]{2})\\.(?=\\s+\\p{Lu}|\\s*$)"
	);

	/** More words mean a missed sentence boundary. */
	static final int MAX_NAME_WORDS = 5;

	private CreatorsTextParser() {
	}

	/** @return the names by role, in the order of appearance */
	static Map<String, List<String>> parse(String text) {
		Map<String, List<String>> credits = new LinkedHashMap<>();

		if(text == null || text.isBlank()) {
			return credits;
		}

		String content = Names.clean(text);
		List<int[]> labels = new ArrayList<>();
		List<String> roles = new ArrayList<>();
		Matcher matcher = LABEL.matcher(content);

		// Labels at the start of the text or of a sentence
		while(matcher.find()) {
			String before = content.substring(0, matcher.start()).strip();

			if(before.isEmpty() || before.endsWith(".") || before.endsWith(";")) {
				labels.add(new int[] { matcher.start(), matcher.end() });
				roles.add(ROLES.get(matcher.group(1)));
			}
		}

		for(int i = 0, n = labels.size(); i < n; ++i) {
			int start = labels.get(i)[1];
			int end = i + 1 < n ? labels.get(i + 1)[0] : content.length();
			String segment = content.substring(start, end);
			Matcher sentence = SENTENCE_END.matcher(segment);

			if(sentence.find()) {
				segment = segment.substring(0, sentence.start());
			}

			for(String name : Names.split(segment)) {
				if(name.split(" ").length <= MAX_NAME_WORDS) {
					credits.computeIfAbsent(roles.get(i), (_) -> new ArrayList<>()).add(name);
				}
			}
		}

		return credits;
	}
}
