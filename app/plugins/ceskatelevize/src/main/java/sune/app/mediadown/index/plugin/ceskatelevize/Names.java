package sune.app.mediadown.index.plugin.ceskatelevize;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Splitting of the website's name lists, e.g. {@code A, B a C a další}. */
final class Names {

	private static final Pattern SEPARATOR = Pattern.compile("\\s*,\\s*|\\s+a\\s+");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");
	private static final String MORE = "další";

	private Names() {
	}

	static String clean(String text) {
		return WHITESPACE.matcher(text.replace(' ', ' ')).replaceAll(" ").strip();
	}

	static List<String> split(String text) {
		List<String> names = new ArrayList<>();

		for(String part : SEPARATOR.split(clean(text))) {
			String name = part.strip();

			while(name.endsWith(".") || name.endsWith(",")) {
				name = name.substring(0, name.length() - 1).strip();
			}

			if(name.startsWith("a ")) {
				name = name.substring(2).strip();
			}

			if(!name.isEmpty() && !name.equals(MORE)) {
				names.add(name);
			}
		}

		return names;
	}
}
