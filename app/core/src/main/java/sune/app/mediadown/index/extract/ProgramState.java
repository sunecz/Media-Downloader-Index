package sune.app.mediadown.index.extract;

import java.time.OffsetDateTime;

/**
 * @param syncedAt When the program was last synchronized with its source.
 * @param active   Whether the program is still present in the source.
 */
public final record ProgramState(OffsetDateTime syncedAt, boolean active) {
}
