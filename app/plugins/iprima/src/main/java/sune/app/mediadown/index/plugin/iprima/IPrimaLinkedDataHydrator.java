package sune.app.mediadown.index.plugin.iprima;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Person;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramAvailability;
import sune.app.mediadown.index.entity.SourceData;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.plugin.iprima.PrimaCommon.Nuxt;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.DefaultLinkedDataCleaner;
import sune.app.mediadown.index.util.DefaultLinkedDataHydrator;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;
import sune.app.mediadown.index.util.LinkedDataCleaner;

/**
 * Hydrates iPrima programs from the JSON-LD and, if available, the Nuxt data of their pages.
 * The source data are {@code {"jsonld": {...}, "nuxt": {...}}}, where {@code nuxt} is the program's
 * object in the Nuxt data. Subdomain pages have none, theirs are
 * {@code {"jsonld": {...}, "hasEpisodes": bool}}.
 */
final class IPrimaLinkedDataHydrator extends DefaultLinkedDataHydrator {

	private static final Logger logger = LoggerFactory.getLogger(IPrimaLinkedDataHydrator.class);

	static final String FORMAT = "iprima/1";

	private static final String KEY_JSONLD = "jsonld";
	private static final String KEY_NUXT = "nuxt";
	/** Source and extra key. */
	static final String KEY_HAS_EPISODES = "hasEpisodes";
	/** Extra key, from the Nuxt {@code distributions}. */
	static final String KEY_DISTRIBUTION = "distribution";

	private static final String SELECTOR_NUXT = "script#__NUXT_DATA__";
	// Excludes bonuses (trailers, clips). CNN's carousel lacks the section's first episodes.
	private static final String SELECTOR_EPISODES = "#episodes-video-holder article, "
		+ "section:has(> #episode-videos-infinite-carousel) article";

	// Volatile or incomplete (episodes) keys
	private static final LinkedDataCleaner NUXT_CLEANER = new DefaultLinkedDataCleaner(Set.of(
		"continuePosition", "isEpisodeToContinue", "autoplay", "upsell", "adKeywords",
		"playItemResponse", "hasPoll", "personsStrip", "bonusesStrip", "bonusesCount", "episodes",
		"videoToPlay", "genreList", "videoPreviewUrl", "videoPreviewLength", "previewAvailable",
		"endCreditTimecode", "broadcastDateTime"
	));

	// Extra keys owned by this hydrator
	private static final List<String> EXTRA_KEYS = List.of(
		"ids", KEY_DISTRIBUTION, "links", "images", "airStatus", "productionType", "durationRange",
		"flags", "labels", "sections", KEY_HAS_EPISODES
	);

	// Nuxt key, extra key; 16x9 is the program's image
	private static final String[][] IMAGES = {
		{ "3x5", "poster" },
		{ "1x1", "square" },
		{ "logo", "logo" },
	};

	// Playable tier without a distribution type
	private static final String TIER_AVAILABLE = "AVAILABLE";

	IPrimaLinkedDataHydrator(Common common, Normalizer normalizer) {
		super(common, normalizer);
	}

	private static JSONCollection programObject(Nuxt nuxt, URI uri) {
		String url = uri.toString();

		for(JSONNode node : nuxt.data()) {
			if(!(node instanceof JSONCollection entry)) {
				continue;
			}

			JSONCollection candidate = entry.getCollection("content"); // Movie

			if(candidate == null) {
				JSONCollection title = entry.getCollection("title"); // Series
				candidate = title != null && title.has("seasons") ? title : null;
			}

			if(candidate != null
					&& (url.equals(candidate.getString("webUrl"))
							|| url.equals(candidate.getString("canonicalUrl")))) {
				return candidate;
			}
		}

		return null;
	}

	static boolean hasNuxt(Document page) {
		return page.selectFirst(SELECTOR_NUXT) != null;
	}

	static boolean hasEpisodes(Document page) {
		return page.selectFirst(SELECTOR_EPISODES) != null;
	}

	// Null if not available
	private static String nuxtData(Program program, Document page) {
		try {
			JSONCollection object = programObject(Nuxt.of(page), program.uri());

			if(object == null) {
				logger.warn("Program not found in Nuxt data: {}", program.uri());
				return null;
			}

			return NUXT_CLEANER.clean(object);
		} catch(RuntimeException ex) {
			// Optional, a website change must not stop indexing
			logger.warn("Invalid Nuxt data: {}: {}", program.uri(), ex.getMessage());
			return null;
		}
	}

	private static String string(JSONCollection data, String name) {
		JSONObject object = data.getObject(name);
		return object != null && object.type() == JSONType.STRING ? object.stringValue() : null;
	}

	private static Integer integer(JSONCollection data, String name) {
		JSONObject object = data.getObject(name);
		return object != null && object.type() == JSONType.INTEGER ? object.intValue() : null;
	}

	private static Integer positive(Integer value) {
		return value != null && value > 0 ? value : null;
	}

	private static List<JSONCollection> collections(JSONCollection data, String name) {
		JSONCollection array = data.getCollection(name);
		List<JSONCollection> list = new ArrayList<>();

		if(array != null) {
			for(JSONNode node : array) {
				if(node instanceof JSONCollection collection) {
					list.add(collection);
				}
			}
		}

		return list;
	}

	private static void putString(JSONCollection target, String name, String value) {
		if(value != null) {
			target.set(name, value);
		}
	}

	private static void putCollection(JSONCollection target, String name, JSONCollection value) {
		if(value != null && !value.isEmpty()) {
			target.set(name, value);
		}
	}

	private static JSONCollection ids(JSONCollection nuxt) {
		JSONCollection ids = JSONCollection.empty();
		putString(ids, "id", string(nuxt, "id"));
		putString(ids, "playId", string(nuxt, "playId"));
		putString(ids, "drupalId", string(nuxt, "drupalId"));
		return ids;
	}

	private static JSONCollection distribution(JSONCollection nuxt) {
		JSONCollection result = JSONCollection.empty();
		JSONCollection tiers = JSONCollection.empty();
		String geoLock = null;

		for(JSONCollection distribution : collections(nuxt, "distributions")) {
			String level = string(distribution, "userLevel");

			if(level == null) {
				continue;
			}

			boolean playable = distribution.getString("error") == null
				&& !distribution.getBoolean("showLock");

			if(!playable) {
				tiers.set(level, JSONObject.ofNull());
				continue;
			}

			String type = string(distribution, "distributionType");
			tiers.set(level, type != null ? type : TIER_AVAILABLE);

			if(geoLock == null) {
				geoLock = string(distribution, "geoLock");
			}
		}

		putString(result, "state", string(nuxt, "publishingState"));
		putCollection(result, "tiers", tiers);
		putString(result, "geoLock", geoLock);
		return result;
	}

	private static JSONCollection links(JSONCollection nuxt) {
		JSONCollection links = JSONCollection.empty();

		for(JSONCollection link : collections(nuxt, "socialLinks")) {
			String network = string(link, "network");

			if(network != null) {
				putString(links, network, string(link, "link"));
			}
		}

		return links;
	}

	private static JSONCollection images(JSONCollection nuxt) {
		JSONCollection images = JSONCollection.empty();
		JSONCollection source = nuxt.getCollection("images");

		if(source != null) {
			for(String[] image : IMAGES) {
				putString(images, image[1], string(source, image[0]));
			}
		}

		return images;
	}

	private static JSONCollection durationRange(JSONCollection nuxt) {
		JSONCollection range = JSONCollection.empty();
		Integer from = positive(integer(nuxt, "durationFrom"));
		Integer to = positive(integer(nuxt, "durationTo"));

		if(from != null) range.set("from", from);
		if(to != null) range.set("to", to);

		return range;
	}

	private static JSONCollection flags(JSONCollection details) {
		JSONCollection flags = JSONCollection.emptyArray();

		for(JSONCollection flag : collections(details, "flags")) {
			String key = string(flag, "key");

			if(key != null) {
				flags.add(key);
			}
		}

		return flags;
	}

	private static boolean isPlayable(JSONCollection distribution) {
		JSONCollection tiers = distribution.getCollection("tiers");

		if(tiers == null) {
			return false;
		}

		for(JSONObject tier : tiers.objectsIterable()) {
			if(tier.type() == JSONType.STRING) {
				return true;
			}
		}

		return false;
	}

	private static JSONCollection copy(JSONCollection data, String name) {
		JSONCollection collection = data.getCollection(name);
		return collection != null ? collection.copy() : null;
	}

	private void fillExtra(Program program, JSONCollection nuxt, JSONCollection details) {
		JSONCollection extra = program.extra();
		putCollection(extra, "ids", ids(nuxt));
		JSONCollection distribution = distribution(nuxt);
		putCollection(extra, KEY_DISTRIBUTION, distribution);

		if(!distribution.isEmpty()) {
			program.availability(isPlayable(distribution) ? ProgramAvailability.VOD : ProgramAvailability.UNAVAILABLE);
		}

		putCollection(extra, "links", links(nuxt));
		putCollection(extra, "images", images(nuxt));
		putString(extra, "airStatus", string(nuxt, "airStatus"));
		putString(extra, "productionType", string(nuxt, "productionType"));
		putCollection(extra, "durationRange", durationRange(nuxt));
		putCollection(extra, "flags", flags(details));
		putCollection(extra, "labels", copy(details, "labels"));
		putCollection(extra, "sections", copy(nuxt, "sections"));
	}

	// Normalized name to identifier
	private Map<String, String> personIds(JSONCollection nuxt, String role) {
		Map<String, String> ids = new HashMap<>();

		for(JSONCollection person : collections(nuxt, "persons")) {
			String name = string(person, "fullName");
			String id = string(person, "id");

			if(name != null && id != null && role.equals(string(person, "type"))) {
				ids.putIfAbsent(normalizer.normalizeText(name), id);
			}
		}

		return ids;
	}

	// Keeps the JSON-LD order; uses the Nuxt people if the JSON-LD have none
	private List<Person> withIds(List<Person> people, JSONCollection nuxt, String role) {
		if(people.isEmpty()) {
			List<Person> fromNuxt = new ArrayList<>();

			for(JSONCollection person : collections(nuxt, "persons")) {
				String name = string(person, "fullName");

				if(name != null && !name.isBlank() && role.equals(string(person, "type"))) {
					fromNuxt.add(common.getPerson(string(person, "id"), name));
				}
			}

			return fromNuxt;
		}

		Map<String, String> ids = personIds(nuxt, role);
		List<Person> result = new ArrayList<>(people.size());

		for(Person person : people) {
			String id = ids.get(normalizer.normalizeText(person.name()));
			result.add(id != null ? common.getPerson(id, person.name()) : person);
		}

		return result;
	}

	private void mapNuxt(Program program, JSONCollection nuxt) {
		// Movie details are in additionals, series ones in the main object
		JSONCollection additionals = nuxt.getCollection("additionals");
		JSONCollection details = additionals != null ? additionals : nuxt;

		Integer year = validYear(integer(details, "year"));

		if(year != null) {
			program.year(year);
		}

		Integer ageRating = validAgeRating(integer(details, "ageRating"));

		if(ageRating != null) {
			program.ageRating(ageRating);
		}

		if(program instanceof Movie movie) {
			Integer length = positive(integer(details, "videoLength"));

			if(length != null) {
				movie.duration(Duration.ofSeconds(length));
			}
		} else if(program instanceof TVSeries series) {
			// Zero for inactive series
			Integer seasons = positive(integer(nuxt, "programSeasonsCount"));
			Integer episodes = positive(integer(nuxt, "programEpisodeCount"));

			if(seasons != null) series.numberOfSeasons(seasons);
			if(episodes != null) series.numberOfEpisodes(episodes);
		}

		program.actors(withIds(program.actors(), nuxt, "actor"));
		program.directors(withIds(program.directors(), nuxt, "director"));
		fillExtra(program, nuxt, details);
	}

	@Override
	protected Request createRequest(URI uri) {
		return Requests.of(uri).GET();
	}

	@Override
	protected SourceData source(Program program, Document page) throws Exception {
		StringBuilder json = new StringBuilder();
		json.append("{\"").append(KEY_JSONLD).append("\":").append(cleaner().clean(linkedData(program, page)));

		if(hasNuxt(page)) {
			String nuxt = nuxtData(program, page);

			if(nuxt != null) {
				json.append(",\"").append(KEY_NUXT).append("\":").append(nuxt);
			}
		} else if(PrimaPlus.HOST.equalsIgnoreCase(program.uri().getHost())) {
			logger.warn("Missing Nuxt data: {}", program.uri());
		} else {
			json.append(",\"").append(KEY_HAS_EPISODES).append("\":").append(hasEpisodes(page));
		}

		return new SourceData(FORMAT, json.append('}').toString());
	}

	/** Accepts both this hydrator's format and plain JSON-LD. */
	@Override
	public void map(Program program, JSONCollection data) {
		JSONCollection jsonld = data.getCollection(KEY_JSONLD);
		JSONCollection nuxt = data.getCollection(KEY_NUXT);

		for(String key : EXTRA_KEYS) {
			program.extra().remove(key);
		}

		program.availability(null);
		super.map(program, jsonld != null ? jsonld : data);

		if(nuxt != null) {
			mapNuxt(program, nuxt);
		}

		JSONObject hasEpisodes = data.getObject(KEY_HAS_EPISODES);

		if(hasEpisodes != null && hasEpisodes.type() == JSONType.BOOLEAN) {
			program.extra().set(KEY_HAS_EPISODES, hasEpisodes.booleanValue());

			if(program.availability() == null) {
				program.availability(hasEpisodes.booleanValue() ? ProgramAvailability.VOD : ProgramAvailability.UNAVAILABLE);
			}
		}
	}
}
