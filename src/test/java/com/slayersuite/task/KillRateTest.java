package com.slayersuite.task;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class KillRateTest
{
	private static final long T0 = 1_000_000_000L;
	private static final long S = 1_000L;
	private static final long MIN = 60_000L;

	@Test
	public void twoQuickKillsAtTheStartAreNoRate()
	{
		// counted between kills alone this read as 1,800 an hour
		KillRate r = new KillRate();
		r.contact(T0);
		r.kills(T0 + 2 * S, 1);
		r.kills(T0 + 4 * S, 1);
		assertEquals(0, r.live(T0 + 4 * S), 0.0);
		assertEquals(0, r.shown(T0 + 4 * S, 0), 0.0);
		// with a usual rate of 500 it starts there, and two quick kills hardly move it
		double shown = r.shown(T0 + 4 * S, 500);
		assertTrue("shown " + shown, shown > 500 && shown < 560);
	}

	@Test
	public void theTimeRunsFromTheFirstContact()
	{
		KillRate r = new KillRate();
		r.contact(T0);
		for (int i = 1; i <= 6; i++)
		{
			r.contact(T0 + i * 20 * S - S);
			r.kills(T0 + i * 20 * S, 1);
		}
		// six kills in two minutes of fighting
		assertEquals(180, r.live(T0 + 2 * MIN), 0.001);
		assertEquals(180, r.shown(T0 + 2 * MIN, 0), 0.001);
	}

	@Test
	public void killsThatLandTogetherAllCount()
	{
		KillRate r = new KillRate();
		r.contact(T0);
		r.kills(T0 + 30 * S, 3);
		r.kills(T0 + 60 * S, 3);
		assertEquals(360, r.live(T0 + 60 * S), 0.001);
	}

	@Test
	public void itLeansOnTheUsualRateEarlyAndNotAtAllAfterTenMinutes()
	{
		KillRate r = new KillRate();
		assertEquals(600, r.shown(T0, 600), 0.0);
		r.contact(T0);
		assertEquals(600, r.shown(T0, 600), 0.001);
		// slaying at twice the usual rate: a kill every three seconds
		double last = 600;
		for (int i = 1; i <= 200; i++)
		{
			long at = T0 + i * 3 * S;
			r.kills(at, 1);
			double shown = r.shown(at, 600);
			assertTrue("never above your own rate", shown <= 1200.0001);
			assertTrue("moving towards it at " + i, shown >= last - 0.0001);
			last = shown;
			if (i == 20)
			{
				// a minute in: nearer the usual rate than your own
				assertTrue("shown " + shown, shown > 600 && shown < 900);
			}
		}
		assertEquals(1200, r.shown(T0 + 10 * MIN, 600), 0.001);
		assertEquals(r.live(T0 + 10 * MIN), r.shown(T0 + 10 * MIN, 600), 0.001);
	}

	@Test
	public void aStretchThatBeginsWithAKillCountsFromThatKill()
	{
		// a cannon's kills, with no fight seen before the first
		KillRate r = new KillRate();
		for (int i = 0; i <= 6; i++)
		{
			r.kills(T0 + i * 10 * S, 1);
		}
		assertEquals(360, r.live(T0 + 60 * S), 0.001);
	}

	@Test
	public void aBreakStartsAfreshAndTheStretchBeforeItStandsIn()
	{
		KillRate r = new KillRate();
		r.contact(T0);
		for (int i = 1; i <= 12; i++)
		{
			r.kills(T0 + i * 10 * S, 1);
		}
		assertEquals(360, r.live(T0 + 2 * MIN), 0.001);
		// standing about: the rate falls for four minutes, then holds
		double idle = r.live(T0 + 4 * MIN);
		assertTrue(idle < 360 && idle > 0);
		assertEquals(r.live(T0 + 6 * MIN), r.live(T0 + 30 * MIN), 0.001);
		// back from the bank: a new stretch, with nothing of its own yet
		long back = T0 + 12 * MIN;
		r.contact(back);
		assertEquals(0, r.live(back), 0.0);
		// a task with no history goes by the stretch before, as it stood when you left
		assertEquals(360, r.shown(back, 0), 0.001);
		// history comes first when there is some
		assertEquals(500, r.shown(back, 500), 0.001);
		// another task keeps nothing
		r.reset();
		assertEquals(0, r.shown(back, 0), 0.0);
	}

	@Test
	public void aHopEndsTheStretchAndKeepsHowItWent()
	{
		KillRate r = new KillRate();
		r.contact(T0);
		for (int i = 1; i <= 12; i++)
		{
			r.kills(T0 + i * 10 * S, 1);
		}
		r.pause();
		assertEquals(0, r.live(T0 + 2 * MIN), 0.0);
		assertEquals(360, r.shown(T0 + 2 * MIN, 0), 0.001);
	}

	@Test
	public void ofALongStretchOnlyTheLastFifteenMinutesCount()
	{
		KillRate r = new KillRate();
		r.contact(T0);
		// twenty minutes at a kill every ten seconds, then ten at a kill every thirty
		long at = T0;
		for (int i = 0; i < 120; i++)
		{
			at += 10 * S;
			r.kills(at, 1);
		}
		for (int i = 0; i < 20; i++)
		{
			at += 30 * S;
			r.kills(at, 1);
		}
		// the last fifteen minutes: five at the old pace, ten at the new
		assertEquals((30 + 20) * 4, r.live(at), 0.5);
	}

	@Test
	public void aSlowTaskDoesNotCollapseWhileTheFirstKillTakesItsTime()
	{
		// a boss at twenty an hour, five minutes into the first kill
		KillRate r = new KillRate();
		r.contact(T0);
		for (int i = 1; i <= 300; i++)
		{
			r.contact(T0 + i * S);
		}
		double shown = r.shown(T0 + 5 * MIN, 20);
		assertTrue("shown " + shown, shown > 10 && shown < 20);
		assertEquals(0, r.live(T0 + 5 * MIN), 0.0);
		r.kills(T0 + 5 * MIN, 1);
		assertEquals(12, r.live(T0 + 5 * MIN), 0.001);
	}
}
