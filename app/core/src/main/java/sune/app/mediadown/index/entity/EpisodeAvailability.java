package sune.app.mediadown.index.entity;

/** The lowest level that unlocks an episode, the best first. */
public enum EpisodeAvailability {
	
	/** Without an account. */
	FREE,
	/** With a free account. */
	ACCOUNT,
	/** With a subscription. */
	PAID,
	/** Listed, but not playable, e.g. not published yet or expired. */
	UNAVAILABLE;
	
	/** @return whether the episode can be played by someone with a suitable account or subscription */
	public boolean isPlayable() {
		return this != UNAVAILABLE;
	}
}
