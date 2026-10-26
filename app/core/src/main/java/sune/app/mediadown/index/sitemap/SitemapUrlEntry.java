package sune.app.mediadown.index.sitemap;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.net.Net;

public final record SitemapUrlEntry(URI loc, Instant lastmod) {
	
	private static final Logger logger = LoggerFactory.getLogger(SitemapUrlEntry.class);
	
	// W3C datetime: year, year-month, date, or date with time and an optional offset
	private static final DateTimeFormatter LASTMOD_FORMAT = new DateTimeFormatterBuilder()
		.appendValue(ChronoField.YEAR, 4)
		.optionalStart().appendLiteral('-').appendValue(ChronoField.MONTH_OF_YEAR, 2)
		.optionalStart().appendLiteral('-').appendValue(ChronoField.DAY_OF_MONTH, 2)
		.optionalStart().appendLiteral('T').append(DateTimeFormatter.ISO_LOCAL_TIME)
		.optionalStart().appendOffsetId()
		.toFormatter();
	
	public SitemapUrlEntry(URI loc, Instant lastmod) {
		this.loc = Objects.requireNonNull(loc);
		this.lastmod = lastmod;
	}
	
	// No offset means UTC. A partial date means the end of that period, since the page may
	// have changed any time during it, so a sync from within the period must not count as current.
	private static Instant parseLastmod(String value) {
		TemporalAccessor parsed = LASTMOD_FORMAT.parse(value);
		LocalDate date = parsed.query(TemporalQueries.localDate());
		LocalTime time = parsed.query(TemporalQueries.localTime());
		
		if(time != null) {
			ZoneOffset offset = parsed.query(TemporalQueries.offset());
			return date.atTime(time).toInstant(offset != null ? offset : ZoneOffset.UTC);
		}
		
		if(date != null) {
			return date.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
		}
		
		if(parsed.isSupported(ChronoField.MONTH_OF_YEAR)) {
			return YearMonth.from(parsed).plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
		}
		
		return Year.from(parsed).plusYears(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
	}
	
	public static final class Builder {
		
		private String loc;
		private String lastmod;
		
		public Builder() {
		}
		
		public Builder reset() {
			loc = null;
			lastmod = null;
			return this;
		}
		
		public SitemapUrlEntry build() {
			if(loc == null) {
				throw new IllegalStateException("Sitemap URL entry without <loc>");
			}
			
			URI uri = Net.uri(loc);
			Instant instant = null;
			
			if(lastmod != null) {
				try {
					instant = parseLastmod(lastmod.strip());
				} catch(DateTimeParseException ex) {
					logger.warn("Invalid lastmod of {}: {}", uri, lastmod);
				}
			}
			
			return new SitemapUrlEntry(uri, instant);
		}
		
		public Builder setLoc(String loc) {
			this.loc = loc;
			return this;
		}
		
		public Builder setLastmod(String lastmod) {
			this.lastmod = lastmod;
			return this;
		}
	}
}
