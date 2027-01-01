package com.slayersuite.history;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SaveClockTest
{
	private static final long MINUTE = 60_000L;
	private static final long TICK = 600L;

	@Test
	public void aSaveThatNeverGoesThroughIsTriedOnceAnInterval()
	{
		SaveClock clock = new SaveClock(MINUTE);
		long start = 1_000_000L;
		int tries = 0;
		// ten minutes of game ticks with a save that fails every time: nothing ever reports a save
		for (long now = start; now < start + 10 * MINUTE; now += TICK)
		{
			if (clock.due(now))
			{
				tries++;
			}
		}
		assertTrue("tried " + tries + " times in ten minutes", tries >= 9 && tries <= 10);
	}

	@Test
	public void theFirstSaveIsDueAtOnce()
	{
		assertTrue(new SaveClock(MINUTE).due(1_000_000L));
	}

	@Test
	public void aSaveElsewherePutsThePeriodicOneAFullIntervalAway()
	{
		SaveClock clock = new SaveClock(MINUTE);
		long t = 1_000_000L;
		assertTrue(clock.due(t));
		// a task change saves half a minute later
		clock.saved(t + 30_000L);
		assertFalse(clock.due(t + MINUTE + 1));
		assertFalse(clock.due(t + 30_000L + MINUTE));
		assertTrue(clock.due(t + 30_000L + MINUTE + 1));
	}

	@Test
	public void notDueAgainUntilTheIntervalHasPassed()
	{
		SaveClock clock = new SaveClock(MINUTE);
		long t = 1_000_000L;
		assertTrue(clock.due(t));
		assertFalse(clock.due(t + TICK));
		assertFalse(clock.due(t + MINUTE));
		assertTrue(clock.due(t + MINUTE + 1));
		assertFalse(clock.due(t + MINUTE + 1 + TICK));
	}
}
