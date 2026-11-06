package sune.app.mediadown.index.entity;

import java.time.Duration;
import java.time.OffsetDateTime;

public class Movie extends AbstractProgram {
	
	private OffsetDateTime datePublished;
	private Duration duration;
	
	@Override
	public ProgramType type() {
		return ProgramType.MOVIE;
	}
	
	public void datePublished(OffsetDateTime datePublished) {
		this.datePublished = datePublished;
	}
	
	public void duration(Duration duration) {
		this.duration = duration;
	}
	
	public OffsetDateTime datePublished() {
		return datePublished;
	}
	
	public Duration duration() {
		return duration;
	}
}
