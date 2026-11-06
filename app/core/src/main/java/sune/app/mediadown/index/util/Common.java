package sune.app.mediadown.index.util;

import sune.app.mediadown.index.entity.Country;
import sune.app.mediadown.index.entity.Genre;
import sune.app.mediadown.index.entity.Person;

public interface Common {
	
	Country getCountryByName(String name);
	Country getCountryByCode(String code);
	
	/**
	 * @param identifier The source's own identifier of the person, e.g. a URL, or {@code null}
	 *                   if not available.
	 * @param name       Name of the person, identifies the person if there is no identifier.
	 */
	Person getPerson(String identifier, String name);
	
	Genre getGenre(String name);
}
