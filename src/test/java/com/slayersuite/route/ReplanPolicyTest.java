package com.slayersuite.route;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class ReplanPolicyTest
{
	private static final int HERE = Packed.of(3164, 3487, 0);
	/** Tiles to the pin while you wander without getting nearer. */
	private static final int FAR = 300;

	@Test
	public void aNewPinIsAlwaysSearched()
	{
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, false, false, HERE, FAR));
		// straight after, and while a search runs: a new pin makes the running answer stale
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 10, false, true, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 20, true, true, HERE, FAR));
	}

	@Test
	public void quietWhileNothingIsDrawn()
	{
		// skilling or bossing with a task: one search for the pin, then one a minute at most
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, false, false, HERE, FAR));
		int searches = 0;
		for (long now = 600; now <= 10 * 60_000L; now += 600)
		{
			ReplanPolicy.Why why = now % 1800 == 0 ? ReplanPolicy.Why.JUMP : ReplanPolicy.Why.DRIFT;
			// walking towards the pin changes nothing while nobody is shown the route
			if (p.take(why, now, false, false, HERE, FAR - (int) (now / 6_000)))
			{
				searches++;
			}
		}
		assertEquals(10, searches);
		assertFalse(p.take(ReplanPolicy.Why.MISSING, 10 * 60_000L + 30_000L, false, false, HERE, FAR));
		// never while one is still running
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 20 * 60_000L, false, true, HERE, FAR));
	}

	@Test
	public void wanderingBacksOffAndFollowingTheRouteRecovers()
	{
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, true, false, HERE, FAR));
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 1_199, true, false, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 1_200, true, false, HERE, FAR));
		assertEquals(2_400, p.driftGap());
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 3_599, true, false, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 3_600, true, false, HERE, FAR));
		assertEquals(4_800, p.driftGap());
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 8_400, true, false, HERE, FAR));
		assertEquals(9_600, p.driftGap());
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 18_000, true, false, HERE, FAR));
		assertEquals(19_200, p.driftGap());
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 37_199, true, false, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 37_200, true, false, HERE, FAR));
		// capped: never slower than this while you are being guided
		assertEquals(ReplanPolicy.MAX_DRIFT_GAP_MS, p.driftGap());
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 67_199, true, false, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 67_200, true, false, HERE, FAR));
		assertEquals(ReplanPolicy.MAX_DRIFT_GAP_MS, p.driftGap());
		// every search starts on your own tile, so standing on its first tiles proves nothing
		p.onRoute(0);
		p.onRoute(ReplanPolicy.PROGRESS_TILES - 1);
		assertEquals(ReplanPolicy.MAX_DRIFT_GAP_MS, p.driftGap());
		// a few tiles along it does: the next step off it is answered quickly again
		p.onRoute(ReplanPolicy.PROGRESS_TILES);
		assertEquals(ReplanPolicy.MIN_GAP_MS, p.driftGap());
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 68_400, true, false, HERE, FAR));
	}

	@Test
	public void closingInYourOwnWayStaysQuick()
	{
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, true, false, HERE, 300));
		// off the chevrons but running at the spot, four tiles nearer every 1.2 s: a fresh route each time, as before
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 1_200, true, false, HERE, 296));
		assertEquals(ReplanPolicy.MIN_GAP_MS, p.driftGap());
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 2_400, true, false, HERE, 292));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 3_600, true, false, HERE, 288));
		assertEquals(ReplanPolicy.MIN_GAP_MS, p.driftGap());
		// then you stop getting nearer: the wait starts to grow
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 4_800, true, false, HERE, 287));
		assertEquals(2_400, p.driftGap());
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 6_000, true, false, HERE, 287));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 7_200, true, false, HERE, 287));
		assertEquals(4_800, p.driftGap());
		// and heading for the spot again brings the quick answer back at once
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 8_400, true, false, HERE, 283));
		assertEquals(ReplanPolicy.MIN_GAP_MS, p.driftGap());
	}

	@Test
	public void walkingInCirclesIsNotClosingIn()
	{
		// laps beside a bank: nearer the pin on half the steps, never nearer than the lap's best corner
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, true, false, HERE, 300));
		int searches = 0;
		int afterTheFirstMinute = 0;
		for (int tick = 1; tick <= 1_000; tick++)
		{
			int phase = tick % 40;
			int toGoal = 300 - (phase < 20 ? phase : 40 - phase);
			if (p.take(ReplanPolicy.Why.DRIFT, tick * 600L, true, false, HERE, toGoal))
			{
				searches++;
				if (tick > 100)
				{
					afterTheFirstMinute++;
				}
			}
		}
		// the old rule searched every second tick: about 500 in these ten minutes
		assertTrue("searches " + searches, searches <= 40);
		// once the wait has grown it stays grown: one search every thirty seconds
		assertEquals(18, afterTheFirstMinute);
	}

	@Test
	public void aTeleportStartsTheMeasureAgain()
	{
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, true, false, HERE, 100));
		// a teleport lands you further from the pin than you were: nearer from there counts again
		assertTrue(p.take(ReplanPolicy.Why.JUMP, 5_000, true, false, HERE, 400));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 6_200, true, false, HERE, 396));
		assertEquals(ReplanPolicy.MIN_GAP_MS, p.driftGap());
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 7_400, true, false, HERE, 392));
		assertEquals(ReplanPolicy.MIN_GAP_MS, p.driftGap());
	}

	@Test
	public void aRunningSearchIsOnlyReplacedByATeleport()
	{
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, true, false, HERE, FAR));
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 5_000, true, true, HERE, FAR));
		assertFalse(p.take(ReplanPolicy.Why.MISSING, 5_000, true, true, HERE, FAR));
		assertFalse(p.take(ReplanPolicy.Why.WAKE, 5_000, true, true, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.JUMP, 5_000, true, true, HERE, FAR));
		// two floors of a staircase in one second do not start two searches
		assertFalse(p.take(ReplanPolicy.Why.JUMP, 5_599, true, true, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.JUMP, 5_600, true, true, HERE, FAR));
	}

	@Test
	public void guidingComingBackSearchesOnce()
	{
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, false, false, HERE, FAR));
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 30_000, false, false, HERE, FAR));
		// the helmet comes out of the bank: the stale plan is replaced at once
		assertTrue(p.take(ReplanPolicy.Why.WAKE, 30_600, true, false, HERE, FAR));
		assertEquals(ReplanPolicy.MIN_GAP_MS, p.driftGap());
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 31_200, true, false, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 31_800, true, false, HERE, FAR));
	}

	@Test
	public void noWayIsNotSearchedAgainFromTheSamePlace()
	{
		ReplanPolicy p = new ReplanPolicy();
		assertFalse(p.noWay());
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, true, false, HERE, FAR));
		p.result(false, HERE, 1_000);
		assertTrue(p.noWay());
		int near = Packed.of(3164 + 40, 3487 - 30, 0);
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 20_000, true, false, near, FAR));
		assertFalse(p.take(ReplanPolicy.Why.JUMP, 20_000, true, false, near, FAR));
		assertFalse(p.take(ReplanPolicy.Why.WAKE, 20_000, true, false, near, FAR));
		// far enough away, or on another floor, the answer may differ
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 20_000, true, false, Packed.of(3164 + 65, 3487, 0), FAR));
		p.result(false, HERE, 21_000);
		assertTrue(p.take(ReplanPolicy.Why.JUMP, 40_000, true, false, Packed.of(3164, 3487, 1), FAR));
		p.result(false, HERE, 41_000);
		// and after five minutes it is tried once more
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 41_000 + ReplanPolicy.NO_WAY_GAP_MS - 1, true, false, near, FAR));
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 41_000 + ReplanPolicy.NO_WAY_GAP_MS, true, false, near, FAR));
	}

	@Test
	public void aLearnedTransportOrANewPinForgetsTheFailure()
	{
		ReplanPolicy p = new ReplanPolicy();
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 0, true, false, HERE, FAR));
		p.result(false, HERE, 1_000);
		assertFalse(p.take(ReplanPolicy.Why.MISSING, 10_000, true, false, HERE, FAR));
		p.newInformation();
		assertFalse(p.noWay());
		assertTrue(p.take(ReplanPolicy.Why.MISSING, 10_000, true, false, HERE, FAR));
		p.result(false, HERE, 11_000);
		assertFalse(p.take(ReplanPolicy.Why.DRIFT, 30_000, true, false, HERE, FAR));
		p.newTarget();
		assertTrue(p.take(ReplanPolicy.Why.DRIFT, 30_000, true, false, HERE, FAR));
		// a search that reaches clears it too
		p.result(false, HERE, 31_000);
		p.result(true, HERE, 32_000);
		assertTrue(p.take(ReplanPolicy.Why.JUMP, 40_000, true, false, HERE, FAR));
	}

	@Test
	public void outOfMemoryRestsEverything()
	{
		ReplanPolicy p = new ReplanPolicy();
		p.pauseUntil(300_000);
		assertFalse(p.take(ReplanPolicy.Why.TARGET, 100_000, true, false, HERE, FAR));
		assertFalse(p.take(ReplanPolicy.Why.JUMP, 299_999, true, false, HERE, FAR));
		assertTrue(p.take(ReplanPolicy.Why.TARGET, 300_000, true, false, HERE, FAR));
	}

	@Test
	public void theSameEstimateIsRecognised()
	{
		List<Planner.Landing> ring = Collections.singletonList(new Planner.Landing("Ring of dueling", "have", Packed.of(3315, 3235, 0), 6));
		List<RouteService.Target> spots = new ArrayList<>(Arrays.asList(
			new RouteService.Target("Slayer Tower", Packed.of(3428, 3545, 1), Collections.emptyList()),
			new RouteService.Target("Smoke Dungeon", Packed.of(3221, 9374, 0), ring)));
		long base = RouteService.estimateSignature(HERE, true, 7_000, spots);
		assertEquals(base, RouteService.estimateSignature(HERE, true, 7_000, new ArrayList<>(spots)));
		// a few steps around the bank are the same place; the other side of the city is not
		assertEquals(base, RouteService.estimateSignature(Packed.of(3164 + 3, 3487 - 6, 0), true, 7_000, spots));
		assertNotEquals(base, RouteService.estimateSignature(Packed.of(3164 + 60, 3487, 0), true, 7_000, spots));
		assertNotEquals(base, RouteService.estimateSignature(Packed.of(3164, 3487, 1), true, 7_000, spots));
		// more transports open to you, the Wilderness setting, or a teleport gained or lost
		assertNotEquals(base, RouteService.estimateSignature(HERE, true, 7_012, spots));
		assertNotEquals(base, RouteService.estimateSignature(HERE, false, 7_000, spots));
		List<RouteService.Target> without = new ArrayList<>(Arrays.asList(
			spots.get(0),
			new RouteService.Target("Smoke Dungeon", Packed.of(3221, 9374, 0), Collections.emptyList())));
		assertNotEquals(base, RouteService.estimateSignature(HERE, true, 7_000, without));
		List<RouteService.Target> slower = new ArrayList<>(Arrays.asList(
			spots.get(0),
			new RouteService.Target("Smoke Dungeon", Packed.of(3221, 9374, 0), Collections.singletonList(new Planner.Landing("Ring of dueling", "bank", Packed.of(3315, 3235, 0), 60)))));
		assertNotEquals(base, RouteService.estimateSignature(HERE, true, 7_000, slower));
	}
}
