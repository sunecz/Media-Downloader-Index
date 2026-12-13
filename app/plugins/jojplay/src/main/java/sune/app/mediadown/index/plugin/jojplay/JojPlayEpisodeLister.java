package sune.app.mediadown.index.plugin.jojplay;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import sune.app.mediadown.index.entity.Episode;
import sune.app.mediadown.index.entity.EpisodeAvailability;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.program.EpisodeLister;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

/**
 * Lists the published and encoded videos tagged with the series' tag, paged by their names. The order
 * is not by date, so the listing always covers the whole series.
 */
final class JojPlayEpisodeLister implements EpisodeLister {

	static final String URL_PLAYER = "https://play.joj.sk/player/";

	static final int PAGE_SIZE = 300;
	static final int MAX_PAGES = 100;

	private static final String COLLECTION = "videos";
	private static final String[] FIELDS = {
		"name", "description", "seasonNumber", "episodeNumber", "duration", "monetizations", "assets", "hide"
	};

	// A name that starts with the episode's number, e.g. "2. Studená vojna"
	private static final Pattern NUMBER_PREFIX = Pattern.compile("^(\\d{1,5})\\.?\\s+(?:epizóda\\s*)?(.+)$", Pattern.CASE_INSENSITIVE);

	private final Firestore.Api api;

	JojPlayEpisodeLister(Function<URI, Request.Builder> requests) {
		this(Firestore.api(requests));
	}

	JojPlayEpisodeLister(Firestore.Api api) {
		this.api = Objects.requireNonNull(api);
	}

	static JSONCollection where(String tagId) {
		return Firestore.and(
			Firestore.filter("tags", "ARRAY_CONTAINS", Firestore.referenceValue(Firestore.ORGANIZATION + "/tags/" + tagId)),
			Firestore.filter("publishedStatus", "EQUAL", Firestore.stringValue("PUBLISHED")),
			Firestore.filter("transcodingStatus", "EQUAL", Firestore.stringValue("ENCODING_DONE"))
		);
	}

	@Override
	public Listing list(TVSeries program, EntryContext context, Mode mode, Set<URI> known) throws Exception {
		String tagId = program.extra() != null ? program.extra().getString("ids.tagId") : null;

		if(tagId == null) {
			return new Listing(List.of(), false);
		}

		List<Episode> episodes = new ArrayList<>();
		JSONCollection where = where(tagId);
		String after = null;

		for(int page = 0;; ++page) {
			if(page >= MAX_PAGES) {
				throw new IllegalStateException("Too many pages of " + program.uri());
			}

			List<JSONCollection> documents = Firestore.resultDocuments(
				api.runQuery(Firestore.DOCUMENTS, Firestore.query(COLLECTION, where, PAGE_SIZE, after, FIELDS))
			);

			for(JSONCollection document : documents) {
				Episode episode = episode(document);

				if(episode != null) {
					episodes.add(episode);
				}
			}

			if(documents.size() < PAGE_SIZE) {
				break;
			}

			after = documents.get(documents.size() - 1).getString("name");
		}

		return new Listing(episodes, true);
	}

	static Episode episode(JSONCollection document) {
		JSONCollection fields = Firestore.fields(document);
		String id = Firestore.id(document.getString("name", ""));
		String name = Firestore.localized(fields.get("name"));
		Integer season = positive(fields.get("seasonNumber"));

		if(id.isEmpty() || name == null || name.isBlank() || season == null || fields.getBoolean("hide")) {
			return null;
		}

		Integer number = positive(fields.get("episodeNumber"));
		String title = name.strip();
		Matcher matcher = NUMBER_PREFIX.matcher(title);

		if(matcher.matches() && number != null && Integer.parseInt(matcher.group(1)) == number) {
			title = matcher.group(2).strip();
		}

		Episode episode = new Episode();
		episode.uri(Net.uri(URL_PLAYER + id));
		episode.title(title);
		episode.season(season);
		episode.number(number);

		String description = Firestore.localized(fields.get("description"));
		episode.description(description == null || description.isBlank() ? null : description.strip());

		if(fields.get("duration") instanceof JSONObject duration && duration.type() == JSONType.INTEGER
				&& duration.longValue() > 0) {
			episode.duration(Duration.ofMillis(duration.longValue()));
		}

		String image = fields.getString("assets.cover.@1.background");

		if(image != null && !image.isBlank()) {
			episode.image(Net.uri(image));
		}

		episode.availability(availability(fields.get("monetizations")));
		episode.extra().set("ids", JSONCollection.ofObject("id", id));
		return episode;
	}

	private static Integer positive(JSONNode node) {
		return node instanceof JSONObject object && object.type() == JSONType.INTEGER && object.longValue() > 0
			&& object.longValue() <= Integer.MAX_VALUE ? Integer.valueOf((int) object.longValue()) : null;
	}

	/**
	 * A subscription among the monetizations means a subscriber, advertisements only mean anyone.
	 * Anything else is unknown.
	 */
	static EpisodeAvailability availability(JSONNode node) {
		if(!(node instanceof JSONCollection monetizations) || monetizations.isEmpty()) {
			return null;
		}

		boolean advertisement = false;

		for(JSONCollection monetization : monetizations.collectionsIterable()) {
			String type = monetization.getString("type");

			if("subscription".equals(type)) {
				return EpisodeAvailability.PAID;
			}

			if("advertisement".equals(type)) {
				advertisement = true;
			} else {
				return null;
			}
		}

		return advertisement ? EpisodeAvailability.FREE : null;
	}
}
