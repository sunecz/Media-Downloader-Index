package sune.app.mediadown.index.plugin.iprima;

import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.entity.Movie;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.TVSeries;
import sune.app.mediadown.index.entity.ProgramType;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.extract.ExtractionBatch;
import sune.app.mediadown.index.extract.ExtractionMode;
import sune.app.mediadown.index.extract.ExtractionScope;
import sune.app.mediadown.index.extract.ProgramExtractNode;
import sune.app.mediadown.index.extract.ProgramState;
import sune.app.mediadown.index.net.Net;
import sune.app.mediadown.index.net.Web;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.net.Web.Response;
import sune.app.mediadown.index.plugin.iprima.IPrimaWebsite.IPrima;
import sune.app.mediadown.index.sitemap.Sitemap;
import sune.app.mediadown.index.sitemap.SitemapProcessor;
import sune.app.mediadown.index.sitemap.SitemapSession;
import sune.app.mediadown.index.sitemap.SitemapUrlEntry;
import sune.app.mediadown.index.sitemap.SitemapUrlIterator;
import sune.app.mediadown.index.util.Storage;

final class PrimaPlus implements IPrima {
	
	private static final Logger logger = LoggerFactory.getLogger(PrimaPlus.class);
	
	private static final URI URI_SITEMAP_MOVIES = Net.uri("https://www.iprima.cz/sitemap-movie.xml");
	private static final URI URI_SITEMAP_TVSERIES = Net.uri("https://www.iprima.cz/sitemap-series.xml");
	
	private final IPrimaWebsite context;
	
	PrimaPlus(IPrimaWebsite context) {
		this.context = context;
	}
	
	private static final Sitemap download(URI sitemapUri, Path file) throws Exception {
		Request request = Requests.of(sitemapUri)
			.header("Accept-Encoding", "gzip")
			.GET();
		
		try(Response.OfStream response = Web.requestStream(request)) {
			int code = response.statusCode();
			
			if(code < 200 || code >= 300) {
				throw new HttpStatusException(code, sitemapUri);
			}
			
			InputStream stream = response.stream();
			
			String encoding = response.headers()
				.firstValue("Content-Encoding")
				.map(String::toLowerCase)
				.orElse(null);
			
			if("gzip".equals(encoding)) {
				stream = new GZIPInputStream(stream);
			}
			
			return Sitemap.of(stream, file);
		}
	}
	
	private final void processSitemap(
		ExtractionScope scope,
		String name,
		URI sitemapUri,
		ProgramType programType,
		Supplier<Program> programFactory
	) throws Exception {
		Path storageDir = Storage.directory().resolve("plugin/iprima/primaplus");
		SitemapSession session = new SitemapSession(storageDir, name);
		ExtractionMode mode = scope.context().mode();
		boolean reindex = mode == ExtractionMode.REINDEX;
		
		try(ExtractionBatch batch = reindex
				? scope.batch(() -> {}, () -> {})
				: scope.batch(session::commit, session::discard)) {
			Sitemap baseline = Sitemap.of(session.previousFile());
			// Re-index the last committed sitemap, so nothing is removed
			Sitemap current = reindex ? baseline : download(sitemapUri, session.currentFile());
			
			if(!reindex && isEmpty(current) && !isEmpty(baseline)) {
				// Would otherwise remove all the programs
				throw new IllegalStateException("Downloaded sitemap is empty: " + sitemapUri);
			}
			
			Map<URI, ProgramState> states = scope.context().programStates(programType, context.name());
			SitemapProcessor<ProgramExtractNode> processor = new PrimaSitemapProcessor(
				baseline, current, states, programFactory, mode.forceSync()
			);
			
			processor.process(batch::add);
			batch.complete();
		}
	}
	
	private static boolean isEmpty(Sitemap sitemap) throws Exception {
		try(SitemapUrlIterator it = sitemap.iterator()) {
			return !it.hasNext();
		}
	}
	
	@Override
	public void extract(ExtractionScope scope) throws Exception {
		Exception failure = null;
		
		for(Sitemaps sitemap : Sitemaps.values()) {
			try {
				processSitemap(
					scope,
					sitemap.name, sitemap.uri, sitemap.programType, sitemap.programFactory
				);
			} catch(Exception ex) {
				logger.error("Failed to process sitemap {}", sitemap.name, ex);
				
				if(failure == null) {
					failure = ex;
				} else {
					failure.addSuppressed(ex);
				}
			}
		}
		
		if(failure != null) {
			throw failure;
		}
	}
	
	private static enum Sitemaps {
		
		MOVIES("sitemap-movie", URI_SITEMAP_MOVIES, ProgramType.MOVIE, Movie::new),
		TVSERIES("sitemap-series", URI_SITEMAP_TVSERIES, ProgramType.TV_SERIES, TVSeries::new);
		
		private final String name;
		private final URI uri;
		private final ProgramType programType;
		private final Supplier<Program> programFactory;
		
		private Sitemaps(String name, URI uri, ProgramType programType, Supplier<Program> programFactory) {
			this.name = name;
			this.uri = uri;
			this.programType = programType;
			this.programFactory = programFactory;
		}
	}
	
	private final class PrimaSitemapProcessor extends SitemapProcessor<ProgramExtractNode> {
		
		private final Supplier<Program> programFactory;
		
		public PrimaSitemapProcessor(
			Sitemap baseline,
			Sitemap current,
			Map<URI, ProgramState> states,
			Supplier<Program> programFactory,
			boolean force
		) {
			super(baseline, current, states, force);
			this.programFactory = programFactory;
		}
		
		@Override
		public ProgramExtractNode processEntry(SitemapUrlEntry entry, SitemapUrlEntryType type) {
			Program program = programFactory.get();
			program.source(context.name());
			program.uri(entry.loc());
			program.active(type != SitemapUrlEntryType.REMOVED);
			
			return context.newProgramNode(program, type);
		}
	}
}
