package sune.app.mediadown.index.entity;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;

import sune.app.mediadown.index.util.JSON;

/** An episode of a TV series, a flat list entry. The season and the number are only what the source states. */
public final class Episode implements Entity {
	
	private URI uri;
	private String title;
	private String description;
	private URI image;
	private Integer season;
	private Integer number;
	private OffsetDateTime datePublished;
	private Duration duration;
	private EpisodeAvailability availability;
	private final JSON.JSONCollection extra = JSON.JSONCollection.empty();
	private boolean active = true;
	
	public void uri(URI uri) {
		this.uri = uri;
	}
	
	public void title(String title) {
		this.title = title;
	}
	
	public void description(String description) {
		this.description = description;
	}
	
	public void image(URI image) {
		this.image = image;
	}
	
	/** {@code null} if not stated. */
	public void season(Integer season) {
		this.season = season;
	}
	
	/** {@code null} if not stated. */
	public void number(Integer number) {
		this.number = number;
	}
	
	public void datePublished(OffsetDateTime datePublished) {
		this.datePublished = datePublished;
	}
	
	public void duration(Duration duration) {
		this.duration = duration;
	}
	
	/** {@code null} if unknown. */
	public void availability(EpisodeAvailability availability) {
		this.availability = availability;
	}
	
	@Override
	public void active(boolean value) {
		this.active = value;
	}
	
	public URI uri() {
		return uri;
	}
	
	public String title() {
		return title;
	}
	
	public String description() {
		return description;
	}
	
	public URI image() {
		return image;
	}
	
	public Integer season() {
		return season;
	}
	
	public Integer number() {
		return number;
	}
	
	public OffsetDateTime datePublished() {
		return datePublished;
	}
	
	public Duration duration() {
		return duration;
	}
	
	public EpisodeAvailability availability() {
		return availability;
	}
	
	/** Open-ended properties, always a JSON object. */
	public JSON.JSONCollection extra() {
		return extra;
	}
	
	@Override
	public boolean active() {
		return active;
	}
	
	@Override
	public URI identifier() {
		return uri;
	}
}
