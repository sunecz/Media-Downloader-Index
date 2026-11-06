package sune.app.mediadown.index.db.support;

import java.time.Duration;

import org.jooq.impl.AbstractConverter;
import org.jooq.types.YearToSecond;

public final class DurationConverter extends AbstractConverter<YearToSecond, Duration> {
	
	private static final long serialVersionUID = 1L;
	
	public DurationConverter() {
		super(YearToSecond.class, Duration.class);
	}
	
	@Override
	public Duration from(YearToSecond databaseObject) {
		return databaseObject == null ? null : databaseObject.toDuration();
	}
	
	@Override
	public YearToSecond to(Duration userObject) {
		return userObject == null ? null : YearToSecond.valueOf(userObject);
	}
}
