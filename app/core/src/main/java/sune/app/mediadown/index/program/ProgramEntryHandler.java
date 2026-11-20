package sune.app.mediadown.index.program;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramType;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.ExtractionMode;
import sune.app.mediadown.index.tracking.Outcome;
import sune.app.mediadown.index.util.LinkedDataHydrator;

/**
 * Handles program entries: extracts the program from its page and synchronizes it. Responses are
 * archived; re-indexing re-extracts from the snapshot, keeping the sync state.
 * <p>
 * The class is {@code kind:lifecycle}, e.g. {@code movie:old} or {@code tv_series:running:young}.
 * The age counts from the publication (or start) date, else from discovery. A {@link Lifecycle}
 * may classify differently and set its classes' default maximum intervals.
 */
public final class ProgramEntryHandler implements EntryHandler {

	private static final Logger logger = LoggerFactory.getLogger(ProgramEntryHandler.class);

	public static final String KIND_MOVIE = "movie";
	public static final String KIND_TV_SERIES = "tv_series";

	/** Age limits in days of {@code young} and {@code recent}. */
	public static final long YOUNG_DAYS = 7L;
	public static final long RECENT_DAYS = 60L;

	private final LinkedDataHydrator hydrator;
	private final Supplier<? extends Program> factory;
	private final ProgramRepository programs;
	private final Lifecycle lifecycle;

	public ProgramEntryHandler(
		LinkedDataHydrator hydrator,
		Supplier<? extends Program> factory,
		ProgramRepository programs
	) {
		this(hydrator, factory, programs, Lifecycle.DEFAULT);
	}

	public ProgramEntryHandler(
		LinkedDataHydrator hydrator,
		Supplier<? extends Program> factory,
		ProgramRepository programs,
		Lifecycle lifecycle
	) {
		this.hydrator = Objects.requireNonNull(hydrator);
		this.factory = Objects.requireNonNull(factory);
		this.programs = Objects.requireNonNull(programs);
		this.lifecycle = Objects.requireNonNull(lifecycle);
	}

	/** @return the kind's program type, {@code null} if not a program kind */
	public static ProgramType typeOf(String kind) {
		return switch(kind) {
			case KIND_MOVIE -> ProgramType.MOVIE;
			case KIND_TV_SERIES -> ProgramType.TV_SERIES;
			default -> null;
		};
	}

	private static boolean isPageFailure(Exception ex) {
		return (ex instanceof HttpStatusException status && status.isPageFailure())
					|| ex instanceof MissingLinkedDataException;
	}

	/** @return the class' age part, from {@code published} if known, else from {@code firstSeen} */
	public static String age(LocalDate published, OffsetDateTime firstSeen, LocalDate today) {
		LocalDate since = published != null ? published : firstSeen.atZoneSameInstant(ZoneOffset.UTC).toLocalDate();
		long days = ChronoUnit.DAYS.between(since, today);
		return days < YOUNG_DAYS ? "young" : days < RECENT_DAYS ? "recent" : "old";
	}

	public static String classOf(String kind, Program program, OffsetDateTime firstSeen, LocalDate today) {
		if(program instanceof TVSeries series) {
			LocalDate end = series.endDate();
			boolean ended = end != null && end.isBefore(today);
			return kind + ":" + (ended ? "ended" : "running") + ":" + age(series.startDate(), firstSeen, today);
		}

		LocalDate published = null;

		if(program instanceof Movie movie && movie.datePublished() != null) {
			published = movie.datePublished().atZoneSameInstant(ZoneOffset.UTC).toLocalDate();
		}

		return kind + ":" + age(published, firstSeen, today);
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		URI uri = Objects.requireNonNull(context.entry().uri());
		String kind = context.entry().kind();
		ProgramType type = Objects.requireNonNull(typeOf(kind), () -> "Not a program kind: " + kind);

		Program program = factory.get();
		program.source(context.entry().source());
		program.uri(uri);
		program.active(true);

		logger.info("Processing {}: {}", program.getClass().getSimpleName(), uri);

		try {
			hydrator.hydrate(program);
		} catch(Exception ex) {
			if(!isPageFailure(ex)) {
				throw ex;
			}

			// Still listed, only its data are outdated
			logger.warn("Page not accessible: {}: {}", uri, ex.getMessage());
			return Outcome.inaccessible((c) -> programs.markInaccessible(type, uri, OffsetDateTime.now()));
		}

		String entryClass = lifecycle.classOf(kind, program, context.entry().firstSeenAt(), LocalDate.now(ZoneOffset.UTC));

		return Outcome.ok(entryClass, (c) -> {
			OffsetDateTime now = OffsetDateTime.now();
			boolean changed = c.mode() == ExtractionMode.REINDEX
				? programs.resync(program, now)
				: programs.sync(program, now);

			Long id = programs.idOf(uri);

			if(id != null) {
				c.linkRef(id);
			}

			return changed;
		});
	}

	@Override
	public boolean archives() {
		return true;
	}

	@Override
	public Duration defaultMaxInterval(String entryClass) {
		Duration max = entryClass != null ? lifecycle.maxInterval(entryClass) : null;
		return max != null ? max : defaultMaxInterval();
	}

	/** Hand-set {@code class_stats} intervals, of the class or its kind, take precedence. */
	public static interface Lifecycle {

		public static final Lifecycle DEFAULT = new Lifecycle() {};

		default String classOf(String kind, Program program, OffsetDateTime firstSeen, LocalDate today) {
			return ProgramEntryHandler.classOf(kind, program, firstSeen, today);
		}

		/** @return {@code null} for the handler's default */
		default Duration maxInterval(String entryClass) {
			return null;
		}
	}
}
