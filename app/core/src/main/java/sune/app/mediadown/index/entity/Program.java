package sune.app.mediadown.index.entity;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import sune.app.mediadown.index.util.JSON;

public interface Program extends Entity, Sourceable {
	
	/** Roles shared by all sources, other roles are a source's own. */
	String ROLE_ACTOR = "actor";
	String ROLE_DIRECTOR = "director";
	
	ProgramType type();
	
	void uri(URI uri);
	void title(String title);
	void description(String description);
	void image(URI imageUri);
	void year(Integer year);
	void ageRating(Integer ageRating);
	void countries(Set<Country> countries);
	/** Sets the role's people in the billing order, an empty list removes the role. */
	void credits(String role, List<Person> people);
	/** Replaces all the credits. */
	void credits(Map<String, List<Person>> credits);
	void genres(Set<Genre> genres);
	void availability(ProgramAvailability availability);
	void expectedChangeAt(OffsetDateTime expectedChangeAt);
	void sourceData(SourceData sourceData);
	
	URI uri();
	String title();
	String description();
	URI image();
	/** Production year. */
	Integer year();
	/** Minimum recommended audience age. */
	Integer ageRating();
	Set<Country> countries();
	/** The people by role, in the billing order. */
	Map<String, List<Person>> credits();
	Set<Genre> genres();
	/** {@code null} if unknown. */
	ProgramAvailability availability();
	/** The next announced change, {@code null} if none. Not stored. */
	OffsetDateTime expectedChangeAt();
	SourceData sourceData();
	
	default List<Person> credits(String role) {
		return credits().getOrDefault(role, List.of());
	}
	
	default void actors(List<Person> actors) {
		credits(ROLE_ACTOR, actors);
	}
	
	default void directors(List<Person> directors) {
		credits(ROLE_DIRECTOR, directors);
	}
	
	default List<Person> actors() {
		return credits(ROLE_ACTOR);
	}
	
	default List<Person> directors() {
		return credits(ROLE_DIRECTOR);
	}
	
	/** Open-ended properties, always a JSON object. */
	JSON.JSONCollection extra();
	
	@Override
	default URI identifier() {
		return uri();
	}
}
