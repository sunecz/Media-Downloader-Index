package sune.app.mediadown.index.program;

import java.time.OffsetDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.entity.ProgramType;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.TrackedEntryEvent;
import sune.app.mediadown.index.tracking.TrackedEntryEvents;

/**
 * Deactivates a program in the same transaction its entry is removed from its listing. A
 * reactivated entry is due at once, its fetch reactivates the program.
 */
@Component
public class ProgramEntryListener {

	private static final Logger logger = LoggerFactory.getLogger(ProgramEntryListener.class);

	public ProgramEntryListener(TrackedEntryEvents events, ProgramRepository programs) {
		events.add(TrackedEntryEvent.DEACTIVATED, (change) -> {
			if(change.uri() == null) {
				return;
			}

			if(ProgramEntryHandler.KIND_PROGRAM.equals(change.kind())) {
				if(programs.deactivate(change.uri(), OffsetDateTime.now())) {
					logger.info("Deactivated program: {}", change.uri());
				}

				return;
			}

			ProgramType type = ProgramEntryHandler.typeOf(change.kind());

			if(type != null && programs.deactivate(type, change.uri(), OffsetDateTime.now())) {
				logger.info("Deactivated {}: {}", type, change.uri());
			}
		});
	}
}
