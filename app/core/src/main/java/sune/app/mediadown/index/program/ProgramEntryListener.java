package sune.app.mediadown.index.program;

import java.time.OffsetDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.entity.ProgramType;
import sune.app.mediadown.index.repository.ProgramRepository;
import sune.app.mediadown.index.tracking.TrackedEntryEvent;
import sune.app.mediadown.index.tracking.TrackedEntryRepository;
import sune.app.mediadown.index.tracking.TrackedEntryEvents;

/**
 * Deactivates a program in the same transaction its entry is removed from its listing. A
 * reactivated entry is due at once, its fetch reactivates the program. The entry of its episodes
 * follows, and starts from the beginning when it is reactivated.
 */
@Component
public class ProgramEntryListener {

	private static final Logger logger = LoggerFactory.getLogger(ProgramEntryListener.class);

	public ProgramEntryListener(
		TrackedEntryEvents events,
		ProgramRepository programs,
		TrackedEntryRepository entries
	) {
		events.add(TrackedEntryEvent.REACTIVATED, (change) -> {
			if(isProgramKind(change.kind()) && change.uri() != null) {
				entries.setStatus(change.source(), ProgramEntryHandler.KIND_EPISODES, EpisodesEntryHandler.uriOf(change.uri()), true);
			}
		});
		events.add(TrackedEntryEvent.DEACTIVATED, (change) -> {
			if(change.uri() == null) {
				return;
			}

			if(isProgramKind(change.kind())) {
				entries.setStatus(change.source(), ProgramEntryHandler.KIND_EPISODES, EpisodesEntryHandler.uriOf(change.uri()), false);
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

	private static boolean isProgramKind(String kind) {
		return ProgramEntryHandler.KIND_PROGRAM.equals(kind) || ProgramEntryHandler.typeOf(kind) != null;
	}
}
