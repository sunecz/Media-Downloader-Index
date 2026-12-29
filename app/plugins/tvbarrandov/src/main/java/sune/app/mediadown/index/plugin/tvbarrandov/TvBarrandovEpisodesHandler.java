package sune.app.mediadown.index.plugin.tvbarrandov;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.plugin.tvbarrandov.Channel.Page;
import sune.app.mediadown.index.plugin.tvbarrandov.Channel.Video;
import sune.app.mediadown.index.plugin.tvbarrandov.ShowTitles.Parsed;
import sune.app.mediadown.index.program.EpisodeLister.Mode;
import sune.app.mediadown.index.program.EpisodePass;
import sune.app.mediadown.index.program.EpisodesEntryHandler;
import sune.app.mediadown.index.repository.EpisodeRepository;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.repository.ProgramRepository.SeriesTitle;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.ExtractionMode;
import sune.app.mediadown.index.tracking.Outcome;
import sune.app.mediadown.index.tracking.TrackedEntry;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * The episodes of all the shows, from the channel's videos titled {@code Show (year/number)}, which are
 * one list for all of them. The year is the season. The dates are not known, the channel's lists only
 * give the age. A claim reads a few pages of the channel, the pass continues from the entry's state.
 */
final class TvBarrandovEpisodesHandler implements EntryHandler {

	static final String SOURCE = "tvbarrandov";
	static final String URL_VIDEO = "https://www.youtube.com/watch?v=";
	static final String URL_IMAGE = "https://i.ytimg.com/vi/%s/hqdefault.jpg";

	static final Duration PAUSE_MIN = Duration.ofSeconds(3);
	static final Duration PAUSE_MAX = Duration.ofSeconds(5);

	private static final String TOKEN = "token";

	private final Channel.Source channel;
	private final ProgramRepository programs;
	private final EpisodeRepository episodes;
	private final Duration pauseMin;
	private final Duration pauseMax;

	TvBarrandovEpisodesHandler(Channel.Source channel, ProgramRepository programs, EpisodeRepository episodes) {
		this(channel, programs, episodes, PAUSE_MIN, PAUSE_MAX);
	}

	TvBarrandovEpisodesHandler(
		Channel.Source channel,
		ProgramRepository programs,
		EpisodeRepository episodes,
		Duration pauseMin,
		Duration pauseMax
	) {
		this.channel = Objects.requireNonNull(channel);
		this.programs = programs;
		this.episodes = episodes;
		this.pauseMin = Objects.requireNonNull(pauseMin);
		this.pauseMax = Objects.requireNonNull(pauseMax);
	}

	/** An episode of the show of the program. */
	record Placed(long programId, Episode episode) {
	}

	/** @return the episode, {@code null} if the video is not of a known show */
	static Placed place(Video video, Map<String, Long> shows) {
		Parsed parsed = ShowTitles.parse(video.title());

		if(parsed == null) {
			return null;
		}

		Long programId = shows.get(ShowTitles.key(parsed.show()));

		if(programId == null) {
			return null;
		}

		Episode episode = new Episode();
		episode.uri(Net.uri(URL_VIDEO + video.id()));
		episode.title(parsed.detail().isEmpty() ? video.title().strip() : parsed.detail());
		episode.season(parsed.year());
		episode.number(parsed.number());
		episode.image(Net.uri(URL_IMAGE.formatted(video.id())));
		episode.duration(video.duration());
		episode.availability(EpisodeAvailability.FREE);
		episode.extra().set("ids", JSONCollection.ofObject("id", video.id()));
		return new Placed(programId, episode);
	}

	private List<SeriesTitle> series() {
		return programs.seriesOf(SOURCE);
	}

	/** @return the programs by the keys of their shows' names, the first to claim a key keeps it */
	static Map<String, Long> shows(List<SeriesTitle> series) {
		Map<String, Long> shows = new LinkedHashMap<>();
		List<SeriesTitle> active = series.stream().filter(SeriesTitle::active).toList();
		active.forEach((show) -> claim(shows, show.title(), show.id()));
		// The videos of a renamed show may keep its former name, which its page is still named by
		active.forEach((show) -> claim(shows, pageName(show.uri()), show.id()));
		series.forEach((show) -> claim(shows, show.title(), show.id()));
		return shows;
	}

	private static void claim(Map<String, Long> shows, String name, long programId) {
		String key = ShowTitles.key(name);

		if(!key.isEmpty()) {
			shows.putIfAbsent(key, programId);
		}
	}

	// The last part of the path, e.g. "/porad/vip-svet/" gives "vip-svet"
	private static String pageName(URI uri) {
		String path = uri.getPath().replaceFirst("/+$", "");
		return path.substring(path.lastIndexOf('/') + 1);
	}

	private void pause() throws InterruptedException {
		long min = pauseMin.toMillis();
		long max = pauseMax.toMillis();

		if(max > 0) {
			Thread.sleep(max > min ? ThreadLocalRandom.current().nextLong(min, max + 1) : max);
		}
	}

	private static List<Placed> placed(Page page, Map<String, Long> shows) {
		List<Placed> placed = new ArrayList<>();

		for(Video video : page.videos()) {
			Placed episode = place(video, shows);

			if(episode != null) {
				placed.add(episode);
			}
		}

		return placed;
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		List<SeriesTitle> series = series();
		Map<String, Long> shows = shows(series);
		List<Long> ids = series.stream().map(SeriesTitle::id).toList();

		return context.mode() == ExtractionMode.REINDEX
			? reindex(shows)
			: process(context.entry(), shows, ids);
	}

	private Outcome process(TrackedEntry entry, Map<String, Long> shows, List<Long> ids) throws Exception {
		EpisodePass pass = EpisodePass.of(entry, true);
		Set<URI> known = pass.mode() == Mode.INCREMENTAL ? episodes.knownOf(ids) : Set.of();
		Read read = read(pass.position(), pass.pages(), pass.mode(), known, shows);
		List<Placed> listed = read.listed();
		boolean abandoned = !read.reached() && pass.pages() + read.pages() >= EpisodePass.MAX_PAGES;
		pass.advance(read.pages(), listed.size(), false, read.position());
		boolean end = read.reached();
		boolean finished = end || abandoned;
		boolean sweep = end && pass.sweeps();
		Outcome.Write write = (_) -> {
			OffsetDateTime now = OffsetDateTime.now();
			boolean changed = sync(listed, pass.startedAt(), now);

			if(sweep) {
				changed |= episodes.deactivateUnseen(ids, pass.startedAt(), now);
			}

			pass.changed(changed);
			return finished ? pass.anyChanged() : changed;
		};

		return finished
			? Outcome.ok(EpisodesEntryHandler.CLASS_RUNNING, write).withState(() -> pass.finished(end, OffsetDateTime.now()))
			: Outcome.more(EpisodesEntryHandler.CLASS_RUNNING, pass::inFlight, write);
	}

	/**
	 * @param position where the claim ended, {@code null} at the end of the channel
	 * @param reached  whether the pass is over: the channel ended, or an incremental pass met the known
	 */
	record Read(List<Placed> listed, int pages, JSONCollection position, boolean reached) {
	}

	/** Reads the pages of a claim, from the position of the pass that has read the given pages. */
	Read read(
		JSONCollection from,
		int done,
		Mode mode,
		Set<URI> known,
		Map<String, Long> shows
	) throws Exception {
		List<Placed> listed = new ArrayList<>();
		JSONCollection position = from;
		boolean reached = false;
		int fetched = 0;

		while(!reached && fetched < EpisodePass.PAGES_PER_CLAIM && done + fetched < EpisodePass.MAX_PAGES) {
			if(fetched > 0) {
				pause();
			}

			Page page = position == null ? channel.first() : channel.next(position.getString(TOKEN));
			++fetched;
			List<Placed> placed = placed(page, shows);
			listed.addAll(placed);
			position = page.next() == null ? null : JSONCollection.ofObject(TOKEN, page.next());
			reached = position == null || mode == Mode.INCREMENTAL && !hasNewOnes(placed, known);
		}

		return new Read(listed, fetched, position, reached);
	}

	private static boolean hasNewOnes(List<Placed> placed, Set<URI> known) {
		return placed.stream().anyMatch((p) -> !known.contains(p.episode().uri()));
	}

	private boolean sync(List<Placed> listed, OffsetDateTime seenAt, OffsetDateTime now) {
		Map<Long, Map<URI, Episode>> byProgram = new LinkedHashMap<>();

		for(Placed placed : listed) {
			byProgram.computeIfAbsent(placed.programId(), (_) -> new LinkedHashMap<>())
				.putIfAbsent(placed.episode().uri(), placed.episode());
		}

		boolean changed = false;

		for(var entry : byProgram.entrySet()) {
			changed |= episodes.syncSlice(
				entry.getKey(), SOURCE, List.copyOf(entry.getValue().values()), seenAt, now
			);
		}

		return changed;
	}

	/** Reads the whole snapshot at once and only adds what it holds. */
	private Outcome reindex(Map<String, Long> shows) throws Exception {
		Archive.Scope scope = Archive.current();

		if(scope != null && !scope.isComplete()) {
			return Outcome.inaccessible((_) -> false);
		}

		List<Placed> listed = new ArrayList<>();

		try {
			Page page = channel.first();

			for(int pages = 1;; ++pages) {
				listed.addAll(placed(page, shows));

				if(page.next() == null || pages >= EpisodePass.MAX_PAGES) {
					break;
				}

				page = channel.next(page.next());
			}
		} catch(Archive.MissException ex) {
			// The snapshot of an incremental pass ends before the last page
			if(listed.isEmpty()) {
				throw ex;
			}
		}

		return Outcome.ok(EpisodesEntryHandler.CLASS_RUNNING, (_) -> {
			OffsetDateTime now = OffsetDateTime.now();
			return sync(listed, now, now);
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
		return Duration.ofDays(7);
	}
}
