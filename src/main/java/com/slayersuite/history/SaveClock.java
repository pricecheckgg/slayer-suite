package com.slayersuite.history;

/**
 * Spaces out the periodic save. Asking whether a save is due starts the wait again, so a save that is
 * skipped or fails is tried a full interval later and not on every tick.
 */
final class SaveClock
{
	private final long everyMs;
	private volatile long lastAt;

	SaveClock(long everyMs)
	{
		this.everyMs = everyMs;
	}

	/** True when a full interval has passed since the last save or try. The try counts from now. */
	boolean due(long now)
	{
		if (now - lastAt <= everyMs)
		{
			return false;
		}
		lastAt = now;
		return true;
	}

	/** A save went through: the next periodic one is a full interval away. */
	void saved(long now)
	{
		lastAt = now;
	}
}
