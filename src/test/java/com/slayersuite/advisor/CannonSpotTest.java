package com.slayersuite.advisor;

import com.slayersuite.data.LocationRecord;
import com.slayersuite.data.MonsterRecord;
import com.slayersuite.data.TaskRecord;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Whether a cannon belongs at a spot, decided from the spot and the monsters before anything asks if you own one. */
public class CannonSpotTest
{
	private static LocationRecord spot(Boolean cannon)
	{
		LocationRecord l = new LocationRecord();
		l.setName("spot");
		l.setCannon(cannon);
		return l;
	}

	private static TaskRecord task(int hitpoints, boolean immune)
	{
		MonsterRecord m = new MonsterRecord();
		m.setName("monster");
		m.setHitpoints(hitpoints);
		m.setCannonImmune(immune);
		TaskRecord rec = new TaskRecord();
		rec.setMonsters(Arrays.asList(m));
		return rec;
	}

	@Test
	public void aSpotThatAllowsACannonSuitsOne()
	{
		assertTrue(Advisor.cannonSuits(spot(true), true, task(120, false)));
		// no dataset entry for the task: nothing speaks against the cannon
		assertTrue(Advisor.cannonSuits(spot(true), true, null));
	}

	@Test
	public void notWhereTheSpotForbidsItOrDoesNotSay()
	{
		assertFalse(Advisor.cannonSuits(spot(false), true, task(120, false)));
		assertFalse(Advisor.cannonSuits(spot(null), true, task(120, false)));
		assertFalse(Advisor.cannonSuits(null, true, task(120, false)));
	}

	@Test
	public void notWhenCannonSpotsAreNotPreferred()
	{
		assertFalse(Advisor.cannonSuits(spot(true), false, task(120, false)));
	}

	@Test
	public void notOnMonstersThatAreImmuneOrDieInAHit()
	{
		assertFalse(Advisor.cannonSuits(spot(true), true, task(120, true)));
		// crawling hands: sixteen Hitpoints, a cannon only spends cannonballs
		assertFalse(Advisor.cannonSuits(spot(true), true, task(16, false)));
	}
}
