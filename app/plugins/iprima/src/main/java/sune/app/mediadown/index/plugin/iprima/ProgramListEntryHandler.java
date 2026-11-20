package sune.app.mediadown.index.plugin.iprima;

import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.Shared;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.net.HTML;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.sitemap.SitemapEntryHandler;
import sune.app.mediadown.index.tracking.EntryContext;
import sune.app.mediadown.index.tracking.EntryContext.Listed;
import sune.app.mediadown.index.tracking.EntryHandler;
import sune.app.mediadown.index.tracking.Outcome;

/** Syncs a subdomain's programs, {@code https://<host>/porady/<slug>}, as the entry's children. */
final class ProgramListEntryHandler implements EntryHandler {

	private static final Logger logger = LoggerFactory.getLogger(ProgramListEntryHandler.class);

	/** Shared by all paged lists. */
	static final int PAGE_SIZE = 1000;

	private static final Pattern PATH_PROGRAM = Pattern.compile("^/porady/([^/]+)/?$");

	private final String childKind;
	private final Lister lister;

	ProgramListEntryHandler(String childKind, Lister lister) {
		this.childKind = Objects.requireNonNull(childKind);
		this.lister = Objects.requireNonNull(lister);
	}

	static String fetch(URI uri) throws Exception {
		Request request = Requests.of(uri)
			.header("Accept-Encoding", "gzip")
			.GET();

		try(Response.OfStream response = Web.requestStream(request)) {
			int code = response.statusCode();

			if(code < 200 || code >= 300) {
				throw new HttpStatusException(code, uri);
			}

			InputStream stream = response.stream();
			String encoding = response.headers()
				.firstValue("Content-Encoding")
				.map((v) -> v.toLowerCase(Locale.ROOT))
				.orElse(null);

			if("gzip".equals(encoding)) {
				stream = new GZIPInputStream(stream);
			}

			try(InputStream input = stream) {
				return new String(input.readAllBytes(), Shared.CHARSET);
			}
		}
	}

	/** @return the program's URI without the query and fragment, {@code null} if not a program of the host */
	static URI programUri(String href, String host) {
		if(href == null || href.isBlank()) {
			return null;
		}

		URI uri;

		try {
			uri = new URI(href.strip());
		} catch(URISyntaxException ex) {
			return null;
		}

		String scheme = uri.getScheme();

		if(scheme == null
				|| !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))
				|| !host.equalsIgnoreCase(uri.getHost())
				|| uri.getRawPath() == null) {
			return null;
		}

		Matcher matcher = PATH_PROGRAM.matcher(uri.getRawPath());

		if(!matcher.matches()) {
			return null;
		}

		return URI.create("https://" + host.toLowerCase(Locale.ROOT) + "/porady/" + matcher.group(1));
	}

	private static void collect(Elements links, String host, Set<URI> target) {
		for(Element link : links) {
			URI uri = programUri(link.absUrl("href"), host);

			if(uri != null) {
				target.add(uri);
			}
		}
	}

	@Override
	public Outcome handle(EntryContext context) throws Exception {
		URI uri = Objects.requireNonNull(context.entry().uri());
		List<URI> programs = lister.list(uri);
		logger.info("Program list {}: {} programs", uri, programs.size());

		List<Listed> children = new ArrayList<>(programs.size());

		for(URI program : programs) {
			children.add(Listed.of(program));
		}

		return Outcome.ok(null, (c) -> {
			EntryContext.Result result = c.discovery().sync(childKind, children);
			logger.info(
				"Program list {}: inserted={}, reactivated={}, hinted={}, deactivated={}",
				uri, result.inserted(), result.reactivated(), result.hinted(), result.deactivated()
			);
			return result.changed();
		});
	}

	@Override
	public Duration defaultMaxInterval() {
		return SitemapEntryHandler.DEFAULT_MAX_INTERVAL;
	}

	@FunctionalInterface
	static interface Lister {

		/** @return the programs in the listed order, without duplicates */
		List<URI> list(URI seed) throws Exception;
	}

	@FunctionalInterface
	static interface Fetcher {

		String fetch(URI uri) throws Exception;
	}

	/** All the programs on the entry's page. */
	static final class StaticPage implements Lister {

		private static final String SELECTOR_LINKS = ".molecule-programme-title a[href]";

		private final Fetcher fetcher;

		StaticPage() {
			this(ProgramListEntryHandler::fetch);
		}

		StaticPage(Fetcher fetcher) {
			this.fetcher = Objects.requireNonNull(fetcher);
		}

		static List<URI> parse(Document document, URI seed) {
			Set<URI> programs = new LinkedHashSet<>();
			collect(document.select(SELECTOR_LINKS), seed.getHost(), programs);
			return List.copyOf(programs);
		}

		@Override
		public List<URI> list(URI seed) throws Exception {
			String content = fetcher.fetch(seed);

			if(content == null || content.isBlank()) {
				return List.of();
			}

			return parse(HTML.parse(content, seed), seed);
		}
	}

	/** The host's paged {@code /snippet/programme/<limit>/<offset>/programme}, empty past the end. */
	static final class Snippet implements Lister {

		private static final String SELECTOR_ITEMS = "article";
		private static final String SELECTOR_LINKS = ".card-small-heading a[href]";

		// Defensive bound, in case the offset is ever ignored
		private static final int MAX_PAGES = 100;

		private final Fetcher fetcher;

		Snippet() {
			this(ProgramListEntryHandler::fetch);
		}

		Snippet(Fetcher fetcher) {
			this.fetcher = Objects.requireNonNull(fetcher);
		}

		static URI pageUri(URI seed, int offset) {
			return URI.create(
				"https://" + seed.getHost() + "/snippet/programme/" + PAGE_SIZE + "/" + offset + "/programme"
			);
		}

		/** @return the page's item count, including the filtered-out ones */
		static int parse(Document document, URI seed, Set<URI> target) {
			Elements items = document.select(SELECTOR_ITEMS);
			collect(items.select(SELECTOR_LINKS), seed.getHost(), target);
			return items.size();
		}

		@Override
		public List<URI> list(URI seed) throws Exception {
			Set<URI> programs = new LinkedHashSet<>();

			for(int page = 0; page < MAX_PAGES; ++page) {
				URI uri = pageUri(seed, page * PAGE_SIZE);
				String content = fetcher.fetch(uri);

				if(content == null || content.isBlank()) {
					break;
				}

				int before = programs.size();
				int items = parse(HTML.parse(content, uri), seed, programs);

				if(items < PAGE_SIZE) {
					break;
				}

				if(programs.size() == before) {
					logger.warn("Program list {}: a full page without new programs, offset ignored?", uri);
					break;
				}
			}

			return List.copyOf(programs);
		}
	}
}
