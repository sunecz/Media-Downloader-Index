package sune.app.mediadown.index.entity;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/** Genre identified by its normalized slug. Equality is defined by the slug only. */
public final class Genre {
	
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");
	
	private final String slug;
	private final String title;
	
	public Genre(String slug, String title) {
		this.slug = Objects.requireNonNull(slug);
		this.title = Objects.requireNonNull(title);
	}
	
	/**
	 * @param normalizedName Normalized name of the genre.
	 * @return The genre's slug, i.e. the lower-cased name with whitespace replaced by hyphens.
	 */
	public static String slugOf(String normalizedName) {
		String name = normalizedName.strip().toLowerCase(Locale.ROOT);
		return WHITESPACE.matcher(name).replaceAll("-");
	}
	
	public String slug() {
		return slug;
	}
	
	public String title() {
		return title;
	}
	
	@Override
	public int hashCode() {
		return slug.hashCode();
	}
	
	@Override
	public boolean equals(Object obj) {
		return this == obj || (obj instanceof Genre other && slug.equals(other.slug));
	}
	
	@Override
	public String toString() {
		return "Genre[slug=" + slug + ", title=" + title + "]";
	}
}
