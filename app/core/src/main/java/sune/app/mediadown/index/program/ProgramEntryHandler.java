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
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.ProgramType;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.ExtractionMode;
import sune.app.mediadown.index.tracking.Outcome;
import sune.app.mediadown.index.tracking.Payload;
import sune.app.mediadown.index.util.LinkedDataHydrator;

/**
 * Handles program entries: extracts the program from its page and synchronizes it. Responses are
 * archived; re-indexing re-extracts from the snapshot, keeping the sync state.
 * <p>
 * The class is {@code kind:lifecycle}, e.g. {@code movie:old} or {@code tv_series:running:young}.
 * Programs that cannot be watched on demand are {@code kind:epg:<age>} or
 * {@code kind:unavailable:<age>}, revisited at most every {@link #MAX_INTERVAL_NOT_VOD}. The age
 * counts from the publication (or start) date, else from discovery. A {@link Lifecycle} may
 * classify differently and set its classes' default maximum intervals.
 * <p>
 * Entries of {@link #KIND_PROGRAM} get their type from the page, see {@link TypedHydrator}. Their
 * classes are named by the program's type, as those of the typed kinds.
 * <p>
 * Series get an entry of their episodes, see {@link EpisodesEntryHandler}.
 */
public final class ProgramEntryHandler implements EntryHandler {

	private static final Logger logger = LoggerFactory.getLogger(ProgramEntryHandler.class);

	public static final String KIND_MOVIE = "movie";
	public static final String KIND_TV_SERIES = "tv_series";
	/** A program whose type is known only from its page. */
	public static final String KIND_PROGRAM = "program";
	/** The entry of the episodes of a series. */
	public static final String KIND_EPISODES = "episodes";

	/** Age limits in days of {@code young} and {@code recent}. */
	public static final long YOUNG_DAYS = 7L;
	public static final long RECENT_DAYS = 60L;

	public static final Duration MAX_INTERVAL_NOT_VOD = Duration.ofDays(60);
	private static final String STATE_EPG = "epg";
	private static final String STATE_UNAVAILABLE = "unavailable";

	private final TypedHydrator hydrator;
	private final ProgramRepository programs;
	private final Lifecycle lifecycle;
	private final String episodesKind;
	private boolean replaceEpisodes;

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
		this(typed(hydrator, factory), programs, lifecycle);
	}

	/** Series get an entry of their episodes, of the given kind. */
	public ProgramEntryHandler(
		LinkedDataHydrator hydrator,
		Supplier<? extends Program> factory,
		ProgramRepository programs,
		String episodesKind
	) {
		this(typed(hydrator, factory), programs, Lifecycle.DEFAULT, episodesKind);
	}

	/** For {@link #KIND_PROGRAM} entries. */
	public ProgramEntryHandler(TypedHydrator hydrator, ProgramRepository programs) {
		this(hydrator, programs, Lifecycle.DEFAULT);
	}

	/** For {@link #KIND_PROGRAM} entries. */
	public ProgramEntryHandler(TypedHydrator hydrator, ProgramRepository programs, Lifecycle lifecycle) {
		this(hydrator, programs, lifecycle, null);
	}

	/** For {@link #KIND_PROGRAM} entries, series get an entry of their episodes, of the given kind. */
	public ProgramEntryHandler(
		TypedHydrator hydrator,
		ProgramRepository programs,
		Lifecycle lifecycle,
		String episodesKind
	) {
		this.hydrator = Objects.requireNonNull(hydrator);
		this.programs = Objects.requireNonNull(programs);
		this.lifecycle = Objects.requireNonNull(lifecycle);
		this.episodesKind = episodesKind;
	}

	/** Lets a series with episodes become a movie, removing its episodes, else it is skipped. */
	public ProgramEntryHandler replaceEpisodes(boolean replaceEpisodes) {
		this.replaceEpisodes = replaceEpisodes;
		return this;
	}

	private static TypedHydrator typed(LinkedDataHydrator hydrator, Supplier<? extends Program> factory) {
		Objects.requireNonNull(hydrator);
		Objects.requireNonNull(factory);

		return new TypedHydrator() {

			@Override
			public Program hydrate(URI uri) throws Exception {
				return hydrate(uri, Payload.EMPTY);
			}

			@Override
			public Program hydrate(URI uri, Payload payload) throws Exception {
				Program program = factory.get();
				program.uri(uri);
				return hydrator.hydrate(program, payload);
			}
		};
	}

	/** @return the kind's program type, {@code null} if not a program kind */
	public static ProgramType typeOf(String kind) {
		return switch(kind) {
			case KIND_MOVIE -> ProgramType.MOVIE;
			case KIND_TV_SERIES -> ProgramType.TV_SERIES;
			default -> null;
		};
	}

	/** @return the kind of the program's type */
	public static String kindOf(Program program) {
		return switch(program.type()) {
			case MOVIE -> KIND_MOVIE;
			case TV_SERIES -> KIND_TV_SERIES;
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

	private static LocalDate published(Program program) {
		if(program instanceof TVSeries series) {
			return series.startDate();
		}

		if(program instanceof Movie movie && movie.datePublished() != null) {
			return movie.datePublished().atZoneSameInstant(ZoneOffset.UTC).toLocalDate();
		}

		return null;
	}

	private static String state(ProgramAvailability availability) {
		if(availability == null) {
			return null;
		}

		return switch(availability) {
			case VOD -> null;
			case EPG -> STATE_EPG;
			case UNAVAILABLE -> STATE_UNAVAILABLE;
		};
	}

	public static String classOf(String kind, Program program, OffsetDateTime firstSeen, LocalDate today) {
		String age = age(published(program), firstSeen, today);
		String state = state(program.availability());

		if(state != null) {
			return kind + ":" + state + ":" + age;
		}

		if(program instanceof TVSeries series) {
			LocalDate end = series.endDate();
			boolean ended = end != null && end.isBefore(today);
			return kind + ":" + (ended ? "ended" : "running") + ":" + age;
		}

		return kind + ":" + age;
	}

	/** @return {@code null} for the handler's default */
	public static Duration maxIntervalOf(String entryClass) {
		if(entryClass == null) {
			return null;
		}

		return entryClass.contains(":" + STATE_EPG + ":") || entryClass.contains(":" + STATE_UNAVAILABLE + ":")
			? MAX_INTERVAL_NOT_VOD
			: null;
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		URI uri = Objects.requireNonNull(context.entry().uri());
		String kind = context.entry().kind();
		ProgramType type = KIND_PROGRAM.equals(kind)
			? null
			: Objects.requireNonNull(typeOf(kind), () -> "Not a program kind: " + kind);

		logger.info("Processing {}: {}", kind, uri);
		Program program;

		try {
			program = hydrator.hydrate(uri, context.payload());
		} catch(Exception ex) {
			if(!isPageFailure(ex)) {
				throw ex;
			}

			// Still listed, only its data are outdated
			logger.warn("Page not accessible: {}: {}", uri, ex.getMessage());
			return Outcome.inaccessible((_) -> type == null
				? programs.markInaccessible(uri, OffsetDateTime.now())
				: programs.markInaccessible(type, uri, OffsetDateTime.now())
			);
		}

		program.source(context.entry().source());
		program.uri(uri);
		program.active(true);

		String entryClass = lifecycle.classOf(
			kindOf(program), program, context.entry().firstSeenAt(), LocalDate.now(ZoneOffset.UTC)
		);

		return Outcome.ok(entryClass, program.expectedChangeAt(), (c) -> {
			OffsetDateTime now = OffsetDateTime.now();
			boolean reindex = c.mode() == ExtractionMode.REINDEX;
			boolean changed = reindex
				? programs.resync(program, now, replaceEpisodes)
				: programs.sync(program, now, replaceEpisodes);

			Long id = programs.idOf(uri);

			if(id != null) {
				c.linkRef(id);

				// Follows the stored type, which a skipped change keeps
				if(episodesKind != null && !reindex && programs.typeOf(uri) == program.type()) {
					URI episodes = EpisodesEntryHandler.uriOf(uri);

					if(program instanceof TVSeries series) {
						c.discovery().ensure(episodesKind, episodes, EpisodesEntryHandler.classOf(series), id);
						c.discovery().setActive(episodesKind, episodes, true);
					} else {
						c.discovery().setActive(episodesKind, episodes, false);
					}
				}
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

	/** Creates the program of the page, a {@link Movie} or a {@link TVSeries}, and hydrates it. */
	@FunctionalInterface
	public static interface TypedHydrator {

		Program hydrate(URI uri) throws Exception;

		/** Ignores the payload by default. */
		default Program hydrate(URI uri, Payload payload) throws Exception {
			return hydrate(uri);
		}
	}

	/** Hand-set {@code class_stats} intervals, of the class or its kind, take precedence. */
	public static interface Lifecycle {

		public static final Lifecycle DEFAULT = new Lifecycle() {};

		default String classOf(String kind, Program program, OffsetDateTime firstSeen, LocalDate today) {
			return ProgramEntryHandler.classOf(kind, program, firstSeen, today);
		}

		/** @return {@code null} for the handler's default */
		default Duration maxInterval(String entryClass) {
			return ProgramEntryHandler.maxIntervalOf(entryClass);
		}
	}
}
