package sune.app.mediadown.index.entity;

/** How a program can be watched, the best way first. */
public enum ProgramAvailability {
	
	/** On demand, paid tiers included. */
	VOD,
	/** Only as a TV broadcast. */
	EPG,
	UNAVAILABLE;
}
