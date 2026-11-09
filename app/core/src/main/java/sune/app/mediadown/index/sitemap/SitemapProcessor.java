package sune.app.mediadown.index.sitemap;

import java.net.URI;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sune.app.mediadown.index.extract.ProgramState;
import sune.app.mediadown.index.util.CheckedConsumer;

public abstract class SitemapProcessor<T> {
	
	private static final Logger logger = LoggerFactory.getLogger(SitemapProcessor.class);
	
	public static enum SitemapUrlEntryType { SYNC, REMOVED; }
	
	private final Sitemap baseline;
	private final Sitemap current;
	private final Map<URI, ProgramState> states;
	private final boolean force;
	
	public SitemapProcessor(Sitemap baseline, Sitemap current, Map<URI, ProgramState> states) {
		this(baseline, current, states, false);
	}
	
	/** @param force sync also the unchanged entries */
	public SitemapProcessor(Sitemap baseline, Sitemap current, Map<URI, ProgramState> states, boolean force) {
		this.baseline = Objects.requireNonNull(baseline);
		this.current = Objects.requireNonNull(current);
		this.states = Objects.requireNonNull(states);
		this.force = force;
	}
	
	// An unknown lastmod counts as changed
	public static boolean needsSync(SitemapUrlEntry entry, ProgramState state) {
		if(state == null || !state.active()) {
			return true;
		}
		
		if(entry.lastmod() == null || state.syncedAt() == null) {
			return true;
		}
		
		return state.syncedAt().toInstant().isBefore(entry.lastmod());
	}
	
	public abstract T processEntry(SitemapUrlEntry entry, SitemapUrlEntryType type);
	
	public void process(CheckedConsumer<? super T> sink) throws Exception {
		int numSync = 0, numRemoved = 0;
		Exception failure = null;
		Set<URI> currentLocs = new HashSet<>();
		
		for(SitemapUrlEntry entry : current) {
			try {
				currentLocs.add(entry.loc());
				
				if(!force && !needsSync(entry, states.get(entry.loc()))) {
					continue;
				}
				
				sink.accept(processEntry(entry, SitemapUrlEntryType.SYNC));
				++numSync;
			} catch(Exception ex) {
				failure = addFailure(failure, entry, ex);
			}
		}
		
		for(SitemapUrlEntry entry : baseline) {
			try {
				if(currentLocs.contains(entry.loc())) {
					continue;
				}
				
				ProgramState state = states.get(entry.loc());
				
				if(state == null || !state.active()) {
					continue;
				}
				
				sink.accept(processEntry(entry, SitemapUrlEntryType.REMOVED));
				++numRemoved;
			} catch(Exception ex) {
				failure = addFailure(failure, entry, ex);
			}
		}
		
		logger.info("Selected: sync={}, removed={}", numSync, numRemoved);
		
		if(failure != null) {
			throw failure;
		}
	}
	
	private static Exception addFailure(Exception failure, SitemapUrlEntry entry, Exception ex) {
		logger.error("Failed to process sitemap entry: {}", entry.loc(), ex);
		
		if(failure == null) {
			return ex;
		}
		
		failure.addSuppressed(ex);
		return failure;
	}
}
