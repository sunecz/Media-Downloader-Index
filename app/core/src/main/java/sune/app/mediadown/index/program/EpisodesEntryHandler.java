package sune.app.mediadown.index.program;

import java.net.URI;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.program.EpisodeLister.Mode;
import sune.app.mediadown.index.program.EpisodeLister.Page;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.ExtractionMode;
import sune.app.mediadown.index.tracking.Outcome;
import sune.app.mediadown.index.tracking.TrackedEntry;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * The episodes of a TV series, an entry of its own besides the series' one. A claim reads a few pages
 * and the pass continues in the next one from the entry's state, so the cost of a claim is bounded. A
 * full pass removes the episodes it did not see, an incremental one only adds.
 */
public final class EpisodesEntryHandler implements EntryHandler {
	
	private static final Logger logger = LoggerFactory.getLogger(EpisodesEntryHandler.class);
	
	public static final String CLASS_RUNNING = "episodes:running";
	public static final String CLASS_ENDED = "episodes:ended";
	
	private static final Duration MAX_INTERVAL_RUNNING = Duration.ofDays(7);
	
	private final EpisodeLister lister;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;
	
	public EpisodesEntryHandler(EpisodeLister lister, ProgramRepository programs, EpisodeRepository episodes) {
		this.lister = Objects.requireNonNull(lister);
		this.programs = Objects.requireNonNull(programs);
		this.episodes = Objects.requireNonNull(episodes);
	}
	
	/** @return the URI of the episodes entry of the program */
	public static URI uriOf(URI program) {
		return URI.create(program + "#episodes");
	}
	
	/** @return the URI of the program of the episodes entry */
	public static URI programOf(URI entry) {
		return URI.create(entry.toString().replaceFirst("#episodes$", ""));
	}
	
	/** @return the class of the entry of the series */
	public static String classOf(TVSeries series) {
		return series.endDate() != null && series.endDate().isBefore(LocalDate.now(ZoneOffset.UTC))
			? CLASS_ENDED
			: CLASS_RUNNING;
	}
	
	@Override
	public Outcome handle(EntryContext context) throws Exception {
		TrackedEntry entry = context.entry();
		Long id = entry.refId() != null ? entry.refId() : programs.idOf(programOf(entry.uri()));
		TVSeries series = id != null ? programs.series(id) : null;
		
		if(series == null) {
			logger.warn("No series of the entry: {}", entry);
			return Outcome.inaccessible((_) -> false);
		}
		
		long programId = id;
		logger.info("Processing episodes: {}", series.uri());
		return context.mode() == ExtractionMode.REINDEX
			? reindex(series, programId)
			: process(entry, series, programId);
	}
	
	private Outcome process(TrackedEntry entry, TVSeries series, long programId) throws Exception {
		EpisodePass pass = EpisodePass.of(entry, lister.newestFirst());
		Set<URI> known = pass.mode() == Mode.INCREMENTAL ? episodes.known(programId) : Set.of();
		List<Episode> listed = new ArrayList<>();
		JSONCollection position = pass.position();
		boolean truncated = false, reached = false;
		int fetched = 0;
		
		while(!reached && fetched < EpisodePass.PAGES_PER_CLAIM && pass.pages() + fetched < EpisodePass.MAX_PAGES) {
			Page page = lister.page(series, position);
			++fetched;
			listed.addAll(page.episodes());
			truncated |= page.truncated();
			position = pass.mode() == Mode.INCREMENTAL && !page.hasNew(known) ? page.nextSection() : page.next();
			reached = position == null;
		}
		
		pass.seasonStated(EpisodeSeasons.assume(listed, pass.seasonStated()));
		boolean abandoned = !reached && pass.pages() + fetched >= EpisodePass.MAX_PAGES;
		pass.advance(fetched, listed.size(), truncated, position);
		
		if(abandoned) {
			logger.warn("Too many pages, the pass is abandoned: {}", series.uri());
		}
		
		boolean end = reached;
		boolean finished = end || abandoned;
		boolean sweep = end && pass.sweeps();
		Outcome.Write write = (_) -> {
			OffsetDateTime now = OffsetDateTime.now();
			boolean changed = episodes.syncSlice(programId, series.source(), listed, pass.startedAt(), now);
			
			if(sweep) {
				changed |= episodes.deactivateUnseen(List.of(programId), pass.startedAt(), now);
			}
			
			pass.changed(changed);
			return finished ? pass.anyChanged() : changed;
		};
		
		String entryClass = classOf(series);
		return finished
			? Outcome.ok(entryClass, write).withState(() -> pass.finished(end, OffsetDateTime.now()))
			: Outcome.more(entryClass, pass::inFlight, write);
	}
	
	/** Reads the whole snapshot at once and only adds what it holds. */
	private Outcome reindex(TVSeries series, long programId) throws Exception {
		Archive.Scope scope = Archive.current();
		
		if(scope != null && !scope.isComplete()) {
			logger.warn("Incomplete snapshot, skipped: {}", series.uri());
			return Outcome.inaccessible((_) -> false);
		}
		
		List<Episode> listed = new ArrayList<>();
		JSONCollection position = null;
		
		try {
			for(int pages = 0; pages < EpisodePass.MAX_PAGES; ++pages) {
				Page page = lister.page(series, position);
				listed.addAll(page.episodes());
				position = page.next();
				
				if(position == null) {
					break;
				}
			}
		} catch(Archive.MissException ex) {
			// The snapshot of an incremental pass ends before the last page
			if(listed.isEmpty()) {
				throw ex;
			}
		}
		
		EpisodeSeasons.assume(listed, false);
		return Outcome.ok(classOf(series), (_) -> {
			OffsetDateTime now = OffsetDateTime.now();
			return episodes.syncSlice(programId, series.source(), listed, now, now);
		});
	}
	
	@Override
	public Archive.Resume archiveResume(TrackedEntry entry) {
		return EpisodePass.resume(entry);
	}
	
	@Override
	public boolean archives() {
		return true;
	}
	
	@Override
	public Duration defaultMaxInterval(String entryClass) {
		return CLASS_RUNNING.equals(entryClass) ? MAX_INTERVAL_RUNNING : defaultMaxInterval();
	}
}
