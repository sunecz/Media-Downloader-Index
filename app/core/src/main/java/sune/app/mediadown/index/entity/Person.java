package sune.app.mediadown.index.entity;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Person identified by a key unique within a source, either the source's own identifier
 * or the normalized name. Equality is defined by the key only.
 */
public final class Person {
	
	private static final String KEY_PREFIX_ID = "id:";
	private static final String KEY_PREFIX_NAME = "name:";
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");
	
	private final String key;
	private final String name;
	
	public Person(String key, String name) {
		this.key = Objects.requireNonNull(key);
		this.name = Objects.requireNonNull(name);
	}
	
	/**
	 * @param identifier     The source's own identifier of the person, e.g. a URL, or {@code null}
	 *                       if not available.
	 * @param normalizedName Normalized name of the person, used if there is no identifier.
	 * @return The person's key, see {@link Person}.
	 */
	public static String keyOf(String identifier, String normalizedName) {
		if(identifier != null && !identifier.isBlank()) {
			return KEY_PREFIX_ID + identifier.strip();
		}
		
		String name = normalizedName.strip().toLowerCase(Locale.ROOT);
		return KEY_PREFIX_NAME + WHITESPACE.matcher(name).replaceAll(" ");
	}
	
	public String key() {
		return key;
	}
	
	public String name() {
		return name;
	}
	
	@Override
	public int hashCode() {
		return key.hashCode();
	}
	
	@Override
	public boolean equals(Object obj) {
		return this == obj || (obj instanceof Person other && key.equals(other.key));
	}
	
	@Override
	public String toString() {
		return "Person[key=" + key + ", name=" + name + "]";
	}
}
