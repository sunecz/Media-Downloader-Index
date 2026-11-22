package sune.app.mediadown.index.entity;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import sune.app.mediadown.index.util.JSON;

public abstract class AbstractProgram implements Program {
	
	private URI uri;
	private String source;
	private String title;
	private String description;
	private URI image;
	private Integer year;
	private Integer ageRating;
	private Set<Country> countries = Set.of();
	private final Map<String, List<Person>> credits = new LinkedHashMap<>();
	private Set<Genre> genres = Set.of();
	private ProgramAvailability availability;
	private OffsetDateTime expectedChangeAt;
	private SourceData sourceData;
	private final JSON.JSONCollection extra = JSON.JSONCollection.empty();
	private boolean active = true;
	
	// Drops duplicates, keeping the first occurrence to preserve the order
	private static List<Person> distinct(List<Person> people) {
		return people == null ? List.of() : List.copyOf(new LinkedHashSet<>(people));
	}
	
	@Override
	public void uri(URI uri) {
		this.uri = uri;
	}
	
	@Override
	public void source(String source) {
		this.source = source;
	}
	
	@Override
	public void title(String title) {
		this.title = title;
	}
	
	@Override
	public void description(String description) {
		this.description = description;
	}
	
	@Override
	public void image(URI image) {
		this.image = image;
	}
	
	@Override
	public void year(Integer year) {
		this.year = year;
	}
	
	@Override
	public void ageRating(Integer ageRating) {
		this.ageRating = ageRating;
	}
	
	@Override
	public void countries(Set<Country> countries) {
		this.countries = countries == null ? Set.of() : new LinkedHashSet<>(countries);
	}
	
	@Override
	public void credits(String role, List<Person> people) {
		Objects.requireNonNull(role);
		List<Person> list = distinct(people);
		
		if(list.isEmpty()) {
			credits.remove(role);
		} else {
			credits.put(role, list);
		}
	}
	
	@Override
	public void credits(Map<String, List<Person>> credits) {
		this.credits.clear();
		
		if(credits != null) {
			credits.forEach(this::credits);
		}
	}
	
	@Override
	public void genres(Set<Genre> genres) {
		this.genres = genres == null ? Set.of() : new LinkedHashSet<>(genres);
	}
	
	@Override
	public void availability(ProgramAvailability availability) {
		this.availability = availability;
	}
	
	@Override
	public void expectedChangeAt(OffsetDateTime expectedChangeAt) {
		this.expectedChangeAt = expectedChangeAt;
	}
	
	@Override
	public void sourceData(SourceData sourceData) {
		this.sourceData = sourceData;
	}
	
	@Override
	public void active(boolean value) {
		this.active = value;
	}
	
	@Override
	public URI uri() {
		return uri;
	}
	
	@Override
	public String source() {
		return source;
	}
	
	@Override
	public String title() {
		return title;
	}
	
	@Override
	public String description() {
		return description;
	}
	
	@Override
	public URI image() {
		return image;
	}
	
	@Override
	public Integer year() {
		return year;
	}
	
	@Override
	public Integer ageRating() {
		return ageRating;
	}
	
	@Override
	public Set<Country> countries() {
		return countries;
	}
	
	@Override
	public Map<String, List<Person>> credits() {
		return Collections.unmodifiableMap(credits);
	}
	
	@Override
	public Set<Genre> genres() {
		return genres;
	}
	
	@Override
	public ProgramAvailability availability() {
		return availability;
	}
	
	@Override
	public OffsetDateTime expectedChangeAt() {
		return expectedChangeAt;
	}
	
	@Override
	public SourceData sourceData() {
		return sourceData;
	}
	
	@Override
	public JSON.JSONCollection extra() {
		return extra;
	}
	
	@Override
	public boolean active() {
		return active;
	}
	
	@Override
	public String toString() {
		return getClass().getSimpleName() + " [uri=" + uri + ", source=" + source + ", title=" + title + "]";
	}
	
	@Override
	public int hashCode() {
		return Objects.hash(uri);
	}
	
	@Override
	public boolean equals(Object obj) {
		return this == obj || (
			obj != null
				&& getClass() == obj.getClass()
				&& Objects.equals(uri, ((AbstractProgram) obj).uri)
		);
	}
}
