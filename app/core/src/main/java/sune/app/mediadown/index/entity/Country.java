package sune.app.mediadown.index.entity;

import java.util.Objects;

/**
 * Country identified by its ISO 3166-1 alpha-2 or ISO 3166-3 code, or {@link #CODE_UNKNOWN}.
 * Equality is defined by the code only.
 */
public final class Country {
	
	public static final String CODE_UNKNOWN = "ZZ";
	
	private final String code;
	private final String title;
	
	public Country(String code, String title) {
		this.code = Objects.requireNonNull(code);
		this.title = Objects.requireNonNull(title);
	}
	
	public String code() {
		return code;
	}
	
	public String title() {
		return title;
	}
	
	public boolean isUnknown() {
		return CODE_UNKNOWN.equals(code);
	}
	
	@Override
	public int hashCode() {
		return code.hashCode();
	}
	
	@Override
	public boolean equals(Object obj) {
		return this == obj || (obj instanceof Country other && code.equals(other.code));
	}
	
	@Override
	public String toString() {
		return "Country[code=" + code + ", title=" + title + "]";
	}
}
