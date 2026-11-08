package sune.app.mediadown.index.entity;

import java.net.URI;
import java.util.List;
import java.util.Set;

import sune.app.mediadown.index.util.JSON;

public interface Program extends Entity, Sourceable {
	
	ProgramType type();
	
	void uri(URI uri);
	void title(String title);
	void description(String description);
	void image(URI imageUri);
	void year(Integer year);
	void ageRating(Integer ageRating);
	void countries(Set<Country> countries);
	void actors(List<Person> actors);
	void directors(List<Person> directors);
	void genres(Set<Genre> genres);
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
	List<Person> actors();
	List<Person> directors();
	Set<Genre> genres();
	SourceData sourceData();
	
	/** Open-ended properties, always a JSON object. */
	JSON.JSONCollection extra();
	
	@Override
	default URI identifier() {
		return uri();
	}
}
