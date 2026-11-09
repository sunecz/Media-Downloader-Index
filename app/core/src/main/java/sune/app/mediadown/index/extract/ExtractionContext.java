package sune.app.mediadown.index.extract;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.archive.Archive;
import sune.app.mediadown.index.entity.Changeable;
import sune.app.mediadown.index.entity.Entity;
import sune.app.mediadown.index.entity.Program;
import sune.app.mediadown.index.entity.ProgramType;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.util.CheckedRunnable;
import sune.app.mediadown.index.util.CheckedSupplier;
import sune.app.mediadown.index.util.Transactions;

@Component
public class ExtractionContext {
	
	private static final Logger logger = LoggerFactory.getLogger(ExtractionContext.class);
	
	private final ProgramRepository programs;
	private final Transactions transactions;
	
	// Real dataset changes only, refreshing the sync timestamp is not one
	private final AtomicInteger changeCount = new AtomicInteger();
	
	private volatile ExtractionMode mode = ExtractionMode.NORMAL;
	
	public ExtractionContext(ProgramRepository programs, Transactions transactions) {
		this.programs = programs;
		this.transactions = transactions;
	}
	
	private static ProgramType type(Class<?> clazz) {
		return ProgramType.of(clazz);
	}
	
	private void countIf(boolean changed) {
		if(changed) {
			changeCount.incrementAndGet();
		}
	}
	
	public boolean canProcessEntity(Changeable entity) {
		return entity.active();
	}
	
	public Entity doUpdate(Entity entity) throws Exception {
		if(!(entity instanceof Program program)) {
			throw new IllegalArgumentException("Unsupported entity: " + entity.getClass().getName());
		}
		
		OffsetDateTime now = OffsetDateTime.now();
		
		if(mode == ExtractionMode.REINDEX) {
			countIf(doTransaction(() -> programs.resync(program, now)));
		} else {
			countIf(doTransaction(() -> programs.sync(program, now)));
		}
		
		// Archive only successful states
		Archive.markSucceeded();
		return entity;
	}
	
	public <T> T doTransaction(CheckedSupplier<T> action) throws Exception {
		return transactions.doTransaction(action);
	}
	
	public void doTransaction(CheckedRunnable action) throws Exception {
		transactions.doTransaction(action);
	}
	
	public void markInaccessible(Class<? extends Entity> clazz, URI identifier) throws Exception {
		if(mode == ExtractionMode.REINDEX) {
			logger.warn("Re-index keeps the sync state, not marked inaccessible: {}", identifier);
			return;
		}
		
		countIf(doTransaction(() -> programs.markInaccessible(type(clazz), identifier, OffsetDateTime.now())));
	}
	
	public void deactivate(Class<? extends Entity> clazz, URI identifier) throws Exception {
		if(mode == ExtractionMode.REINDEX) {
			logger.warn("Re-index keeps the sync state, not deactivated: {}", identifier);
			return;
		}
		
		countIf(doTransaction(() -> programs.deactivate(type(clazz), identifier, OffsetDateTime.now())));
	}
	
	public Map<URI, ProgramState> programStates(ProgramType type, String source) {
		return programs.programStates(type, source);
	}
	
	public ExtractionMode mode() {
		return mode;
	}
	
	public void mode(ExtractionMode mode) {
		this.mode = Objects.requireNonNull(mode);
	}
	
	public int changeCount() {
		return changeCount.get();
	}
	
	public void resetChangeCount() {
		changeCount.set(0);
	}
}
