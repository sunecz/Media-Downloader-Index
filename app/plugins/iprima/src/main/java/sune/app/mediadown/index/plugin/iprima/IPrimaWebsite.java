package sune.app.mediadown.index.plugin.iprima;

import java.net.URI;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.exception.HttpStatusException;
import sune.app.mediadown.index.exception.MissingLinkedDataException;
import sune.app.mediadown.index.extract.ExtractionContext;
import sune.app.mediadown.index.extract.ExtractionScope;
import sune.app.mediadown.index.extract.Extractor;
import sune.app.mediadown.index.extract.ProgramExtractNode;
import sune.app.mediadown.index.net.Web.Request;
import sune.app.mediadown.index.sitemap.SitemapProcessor.SitemapUrlEntryType;
import sune.app.mediadown.index.normalization.Normalizer;
import sune.app.mediadown.index.util.Common;
import sune.app.mediadown.index.util.DefaultLinkedDataHydrator;
import sune.app.mediadown.index.util.LinkedDataHydrator;

public final class IPrimaWebsite implements Website {
	
	private final LinkedDataHydrator hydrator;
	private final IPrima[] webs;
	
	// Allow to create an instance when registering the engine
	public IPrimaWebsite(Common common, Normalizer normalizer) {
		this.hydrator = new IPrimaLinkedDataHydrator(common, normalizer);
		this.webs = new IPrima[] {
			new PrimaPlus(this),
		};
	}
	
	@Override
	public void extract(ExtractionScope scope) throws Exception {
		Exception failure = null;
		
		for(IPrima web : webs) {
			try {
				web.extract(scope);
			} catch(Exception ex) {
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
	
	ProgramExtractNode newProgramNode(Program program, SitemapUrlEntryType type) {
		return new IPrimaProgramExtractNode(program, type);
	}
	
	@Override
	public String name() {
		return "iprima";
	}
	
	@Override
	public String title() {
		return "iPrima";
	}
	
	static interface IPrima {
		
		void extract(ExtractionScope scope) throws Exception;
	}
	
	private static final class IPrimaLinkedDataHydrator extends DefaultLinkedDataHydrator {
		
		public IPrimaLinkedDataHydrator(Common common, Normalizer normalizer) {
			super(common, normalizer);
		}
		
		@Override
		protected Request createRequest(URI uri) {
			return Requests.of(uri).GET();
		}
	}
	
	private final class IPrimaProgramExtractNode extends ProgramExtractNode {
		
		private static final Logger logger = LoggerFactory.getLogger(IPrimaProgramExtractNode.class);
		
		private final SitemapUrlEntryType type;
		
		public IPrimaProgramExtractNode(Program program, SitemapUrlEntryType type) {
			super(program);
			this.type = type;
		}
		
		private static boolean isPageFailure(Exception ex) {
			return (ex instanceof HttpStatusException status && status.isPageFailure())
						|| ex instanceof MissingLinkedDataException;
		}
		
		@Override
		public void extract(Extractor extractor, ExtractionContext context) throws Exception {
			logger.info("Processing {}: {}", program.getClass().getSimpleName(), program.getUri());
			
			try {
				if(type == SitemapUrlEntryType.REMOVED) {
					context.deactivate(program.getClass(), program.getUri());
				} else {
					context.doUpdate(hydrator.hydrate(program));
				}
			} catch(Exception ex) {
				if(!isPageFailure(ex)) {
					throw ex;
				}
				
				// Still active in the sitemap, only its data are outdated
				logger.warn("Page not accessible: {}: {}", program.getUri(), ex.getMessage());
				context.markInaccessible(program.getClass(), program.getUri());
			}
		}
	}
}
