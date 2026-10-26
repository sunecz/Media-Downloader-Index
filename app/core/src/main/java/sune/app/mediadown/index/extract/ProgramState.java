package sune.app.mediadown.index.extract;

import java.time.OffsetDateTime;

public final record ProgramState(OffsetDateTime changedDate, boolean active) {
}
