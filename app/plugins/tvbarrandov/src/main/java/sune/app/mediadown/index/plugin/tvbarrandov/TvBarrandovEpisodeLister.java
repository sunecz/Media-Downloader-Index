package sune.app.mediadown.index.plugin.tvbarrandov;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.plugin.tvbarrandov.ChannelVideos.Video;
import sune.app.mediadown.index.plugin.tvbarrandov.ShowTitles.Parsed;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * Lists the episodes of a show from the channel's videos titled {@code Show (year/number)}. The year is
 * the season. The dates are not known, the channel's lists only give the age. The newest videos come
 * first, so an incremental listing stops at the first page without a new episode of the show.
 */
final class TvBarrandovEpisodeLister implements EpisodeLister {

	static final String URL_VIDEO = "https://www.youtube.com/watch?v=";
	static final String URL_IMAGE = "https://i.ytimg.com/vi/%s/hqdefault.jpg";

	private final ChannelVideos channel;

	TvBarrandovEpisodeLister(ChannelVideos channel) {
		this.channel = Objects.requireNonNull(channel);
	}

	/** @return the episode, {@code null} if the video is not of the show */
	static Episode episode(Video video, String showKey) {
		Parsed parsed = ShowTitles.parse(video.title());

		if(parsed == null || !showKey.equals(ShowTitles.key(parsed.show()))) {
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
		return episode;
	}

	@Override
	public Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		String showKey = ShowTitles.key(program.title());
		boolean full = mode == Mode.FULL;

		if(showKey.isEmpty()) {
			return new Listing(List.of(), false);
		}

		List<Video> videos = channel.videos(full, (page) -> page.stream()
			.map((video) -> episode(video, showKey))
			.anyMatch((episode) -> episode != null && !known.contains(episode.uri())));
		List<Episode> episodes = new ArrayList<>();

		for(Video video : videos) {
			Episode episode = episode(video, showKey);

			if(episode != null) {
				episodes.add(episode);
			}
		}

		return new Listing(episodes, full);
	}
}
