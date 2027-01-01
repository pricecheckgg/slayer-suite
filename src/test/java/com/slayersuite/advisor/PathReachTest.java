package com.slayersuite.advisor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** When the floor search has nothing to find, which it must know before it scans the loaded area, and never wrongly. */
public class PathReachTest
{
	private static final int SIZE = 104;
	/** The reach an entrance is allowed from its spot, as the search measures it. */
	private static final int REACH = 150;

	private static List<List<Integer>> pins(int... xy)
	{
		List<List<Integer>> out = new ArrayList<>();
		for (int i = 0; i + 1 < xy.length; i += 2)
		{
			out.add(Arrays.asList(xy[i], xy[i + 1]));
		}
		return out;
	}

	@Test
	public void inYourHouseWithASpotPinnedThereIsNothingToFind()
	{
		// a house instance lies far from everywhere; the Slayer Tower is pinned
		WorldPoint here = new WorldPoint(1950, 7100, 1);
		WorldPoint tower = new WorldPoint(3421, 3567, 0);
		assertTrue(PathOverlay.nothingToFind(1900, 7050, SIZE, 1, tower, pins(3420, 3560, 3425, 3570), here, 150, true));
		// even when the setting would let the line point that far, an instance has no direction to point in
		assertTrue(PathOverlay.nothingToFind(1900, 7050, SIZE, 1, tower, null, here, 100_000, true));
	}

	@Test
	public void aSpotFarAcrossTheMapIsNothingToFindEither()
	{
		WorldPoint here = new WorldPoint(3200, 3200, 0);
		WorldPoint spot = new WorldPoint(1700, 3600, 0);
		assertTrue(PathOverlay.nothingToFind(3150, 3150, SIZE, 0, spot, null, here, 150, false));
		// a long setting lets the line point toward it from the edge of the loaded area
		assertFalse(PathOverlay.nothingToFind(3150, 3150, SIZE, 0, spot, null, here, 5000, false));
	}

	@Test
	public void aSpotOrASpawnInTheLoadedAreaIsSearchedFor()
	{
		WorldPoint here = new WorldPoint(3200, 3200, 0);
		assertFalse(PathOverlay.nothingToFind(3150, 3150, SIZE, 0, new WorldPoint(3240, 3160, 0), null, here, 150, false));
		assertFalse(PathOverlay.nothingToFind(3150, 3150, SIZE, 0, new WorldPoint(3240, 3160, 0), null, here, 150, true));
		// the middle of the spawns is outside, one spawn is inside
		assertFalse(PathOverlay.nothingToFind(3150, 3150, SIZE, 0, new WorldPoint(3900, 3160, 0), pins(3910, 3160, 3250, 3155), here, 150, false));
	}

	@Test
	public void aWayUpOrDownNearbyIsSearchedFor()
	{
		// the spot is a floor up: its tile is in the area, stairs may lead there
		WorldPoint here = new WorldPoint(3200, 3200, 0);
		assertFalse(PathOverlay.nothingToFind(3150, 3150, SIZE, 0, new WorldPoint(3240, 3160, 1), null, here, 150, false));
		// the Catacombs lie under Kourend: at the statue the dust devils are less than an entrance's reach away
		WorldPoint statue = new WorldPoint(1643, 3673, 0);
		WorldPoint devils = new WorldPoint(1713, 10019, 0);
		assertFalse(PathOverlay.nothingToFind(1600, 3630, SIZE, 0, devils, pins(1713, 10039), statue, 150, false));
		// from Lumbridge they are not
		assertTrue(PathOverlay.nothingToFind(3170, 3170, SIZE, 0, devils, pins(1713, 10039), new WorldPoint(3222, 3218, 0), 150, false));
	}

	@Test
	public void theLeastDistanceIsMeasuredToTheEdgeOfTheArea()
	{
		assertEquals(0, PathOverlay.leastDistance(3150, 3150, SIZE, new WorldPoint(3200, 3200, 0)), 0.001);
		// the last tile of the area is 3253
		assertEquals(47, PathOverlay.leastDistance(3150, 3150, SIZE, new WorldPoint(3300, 3200, 0)), 0.001);
		assertEquals(50, PathOverlay.leastDistance(3150, 3150, SIZE, new WorldPoint(3120, 3110, 0)), 0.001);
		// a dungeon tile counts as the ground above it
		assertEquals(0, PathOverlay.leastDistance(3150, 3150, SIZE, new WorldPoint(3200, 9600, 0)), 0.001);
		assertEquals(0, PathOverlay.leastDistance(3150, 9550, SIZE, new WorldPoint(3200, 3200, 0)), 0.001);
		// an area across the line where dungeons begin claims nothing
		assertEquals(0, PathOverlay.leastDistance(3150, 6350, SIZE, new WorldPoint(9000, 100, 0)), 0.001);
	}

	/** Whatever the numbers, "nothing to find" is only said when no tile of the area could be the spot, a spawn, or an entrance in reach. */
	@Test
	public void nothingToFindIsNeverSaidWhereTheSearchCouldFindSomething()
	{
		Random random = new Random(11L);
		int said = 0;
		for (int round = 0; round < 4000; round++)
		{
			int baseX = 1000 + random.nextInt(3000);
			// one round in four sits near the line where dungeons begin
			int baseY = round % 4 == 0 ? 6250 + random.nextInt(250) : 1000 + random.nextInt(9500);
			int plane = random.nextInt(4);
			int reach = 400;
			WorldPoint here = new WorldPoint(baseX + random.nextInt(SIZE), baseY + random.nextInt(SIZE), plane);
			int dy = random.nextInt(2 * reach) - reach + (random.nextInt(3) == 0 ? (baseY >= 6400 ? -6400 : 6400) : 0);
			WorldPoint dest = new WorldPoint(Math.max(0, here.getX() + random.nextInt(2 * reach) - reach), Math.max(0, here.getY() + dy), random.nextInt(4));
			List<List<Integer>> pins = random.nextBoolean() ? Collections.emptyList()
				: pins(dest.getX() + random.nextInt(60) - 30, dest.getY() + random.nextInt(60) - 30, dest.getX() + random.nextInt(60) - 30, dest.getY() + random.nextInt(60) - 30);
			int max = 50 + random.nextInt(400);
			boolean instance = random.nextInt(5) == 0;
			if (!PathOverlay.nothingToFind(baseX, baseY, SIZE, plane, dest, pins, here, max, instance))
			{
				continue;
			}
			said++;
			String where = "area " + baseX + "," + baseY + " floor " + plane + " spot " + dest + " from " + here;
			// the search's own tests, tile by tile
			boolean spotInArea = dest.getPlane() == plane && dest.getX() >= baseX && dest.getX() < baseX + SIZE && dest.getY() >= baseY && dest.getY() < baseY + SIZE;
			assertFalse(where, spotInArea);
			for (List<Integer> pin : pins)
			{
				boolean pinInArea = dest.getPlane() == plane && pin.get(0) >= baseX && pin.get(0) < baseX + SIZE && pin.get(1) >= baseY && pin.get(1) < baseY + SIZE;
				assertFalse(where + " spawn " + pin, pinInArea);
			}
			for (int x = baseX; x < baseX + SIZE; x++)
			{
				for (int y = baseY; y < baseY + SIZE; y++)
				{
					double far = Math.hypot(x - dest.getX(), Advisor.surfaceY(y) - Advisor.surfaceY(dest.getY()));
					assertTrue(where + " tile " + x + "," + y, far > REACH);
				}
			}
			double len = Math.hypot(dest.getX() - here.getX(), Advisor.surfaceY(dest.getY()) - Advisor.surfaceY(here.getY()));
			assertTrue(where, len < 1 || len > max || instance);
		}
		assertTrue("the rounds reach the case at all: " + said, said > 200);
	}
}
