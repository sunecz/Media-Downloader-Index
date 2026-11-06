package sune.app.mediadown.index.entity;

public enum ProgramType {
	
	MOVIE, TV_SERIES;
	
	public static ProgramType of(Class<?> clazz) {
		if(Movie.class.isAssignableFrom(clazz)) return MOVIE;
		if(TVSeries.class.isAssignableFrom(clazz)) return TV_SERIES;
		throw new IllegalArgumentException("Not a program type: " + clazz.getName());
	}
}
