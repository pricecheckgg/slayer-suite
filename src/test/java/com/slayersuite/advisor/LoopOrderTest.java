package com.slayersuite.advisor;

import com.slayersuite.data.TravelPoints;
import java.util.Arrays;
import java.util.List;
import java.util.function.ToIntFunction;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The bank the guide picks between tasks, what counts as a landing on the way there, and when the card leads with a teleport. */
public class LoopOrderTest
{
	private static TravelPoints.Point bank(String name, int x, int y)
	{
		return new TravelPoints.Point(name, x, y, 0, true, "", -1, "");
	}

	@Test
	public void theQuickestBankWinsNotTheNearest()
	{
		TravelPoints.Point canifis = bank("Canifis bank", 3512, 3478);
		TravelPoints.Point ferox = bank("Ferox", 3130, 3632);
		TravelPoints.Point edgeville = bank("Edgeville bank", 3095, 3494);
		List<TravelPoints.Point> banks = Arrays.asList(canifis, ferox, edgeville);
		// in the Slayer Tower with a ring of dueling, which lands twenty tiles from the Ferox bank
		int x = 3420;
		int y = 3550;
		ToIntFunction<TravelPoints.Point> ticks = b -> Math.min(LoopGuide.runTicks(TravelPoints.distance(b, x, y)),
			10 + LoopGuide.runTicks(TravelPoints.distance(b, 3150, 3635)));
		List<TravelPoints.Point> order = LoopGuide.quickest(banks, ticks, x, y, 2);
		assertEquals(2, order.size());
		assertEquals("Ferox", order.get(0).getName());
		// with no count to go by, the straight line decides as it did before
		assertEquals("Canifis bank", LoopGuide.quickest(banks, null, x, y, 1).get(0).getName());
	}

	@Test
	public void equalCountsGoToTheNearerBank()
	{
		TravelPoints.Point near = bank("Near", 3010, 3000);
		TravelPoints.Point far = bank("Far", 3090, 3000);
		List<TravelPoints.Point> order = LoopGuide.quickest(Arrays.asList(far, near), b -> 7, 3000, 3000, 2);
		assertEquals("Near", order.get(0).getName());
	}

	@Test
	public void runningCoversTwoTilesATick()
	{
		assertEquals(0, LoopGuide.runTicks(0));
		assertEquals(1, LoopGuide.runTicks(1));
		assertEquals(1, LoopGuide.runTicks(2));
		assertEquals(66, LoopGuide.runTicks(132));
		assertEquals(0, LoopGuide.runTicks(-5));
	}

	@Test
	public void theTeleportLeadsOnlyWhenItIsClearlyQuicker()
	{
		// twenty seconds off a forty second walk
		assertTrue(Advisor.teleportFirst(33, 66));
		// six seconds: the walk is the simpler thing to say
		assertFalse(Advisor.teleportFirst(10, 66));
		// eighteen seconds off four minutes is not a quarter of the trip
		assertFalse(Advisor.teleportFirst(30, 400));
		assertFalse(Advisor.teleportFirst(0, 0));
	}

	@Test
	public void onTheWayToABankNothingComesOutOfTheBank()
	{
		int[] ferox = {3150, 3635};
		assertEquals(10, Advisor.landingTicks(new TravelOption("Ring of dueling", 2, true, "carried", ferox), true));
		assertEquals(10, Advisor.landingTicks(new TravelOption("Varrock Teleport", 2, true, "spell", ferox), true));
		assertEquals(18, Advisor.landingTicks(new TravelOption("House: Kharyrll Portal", 2, true, "in your house", ferox), true));
		assertEquals(60, Advisor.landingTicks(new TravelOption("House: Kharyrll Portal", 3, true, "in your house (no quick way home)", ferox), true));
		assertEquals(-1, Advisor.landingTicks(new TravelOption("Ring of dueling", 2, true, "in bank", ferox), true));
		assertEquals(-1, Advisor.landingTicks(new TravelOption("Ring of dueling", 2, true, "seen in your bank before", ferox), true));
		assertEquals(-1, Advisor.landingTicks(new TravelOption("Kharyrll Teleport", 3, true, "needs the ancient spellbook", ferox), true));
		// for a task spot the bank trip is still worth counting
		assertEquals(90, Advisor.landingTicks(new TravelOption("Ring of dueling", 2, true, "in bank", ferox), false));
		assertEquals(120, Advisor.landingTicks(new TravelOption("Kharyrll Teleport", 3, true, "needs the ancient spellbook", ferox), false));
		assertEquals(-1, Advisor.landingTicks(new TravelOption("Ring of dueling", 2, false, "not owned", ferox), false));
		assertEquals(-1, Advisor.landingTicks(new TravelOption("Ring of dueling", 2, true, "carried", null), false));
		assertEquals(-1, Advisor.landingTicks(new TravelOption("Fairy ring CKS", 2, true, "fairy rings", ferox), false));
		assertEquals(-1, Advisor.landingTicks(null, false));
	}

	@Test
	public void aBoatIsReachedOnlyWithAGreaterFocusAtADock()
	{
		assertTrue(AccountState.boatReachable(2, 60));
		assertTrue(AccountState.boatReachable(2, 0));
		assertFalse("a basic focus only lets the boat be summoned", AccountState.boatReachable(1, 60));
		assertFalse(AccountState.boatReachable(0, 60));
		assertFalse("lost at sea", AccountState.boatReachable(2, 253));
		assertFalse("capsized", AccountState.boatReachable(2, 254));
		assertFalse("in a bottle", AccountState.boatReachable(2, 255));
	}
}
