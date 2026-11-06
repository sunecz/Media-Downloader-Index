package sune.app.mediadown.index.entity;

import java.util.Objects;

/**
 * Cleaned-up data of a program as obtained from its source, kept to be able to re-derive
 * the program's fields without fetching them again.
 *
 * @param format Format of the data, e.g. {@code jsonld}. May contain a version.
 * @param json   Minified JSON of the data.
 */
public record SourceData(String format, String json) {
	
	public static final String FORMAT_JSONLD = "jsonld";
	
	public SourceData {
		Objects.requireNonNull(format);
		Objects.requireNonNull(json);
	}
}
