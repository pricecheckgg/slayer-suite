package com.slayersuite.route;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Searches that share buffers must find exactly the routes they found when each made its own:
 * against the search as it was (ReferenceSearch), with new buffers, and with buffers that earlier
 * searches have left in every state a search can end in.
 */
public class SearchBuffersTest
{
	static final int ANY_COST = Integer.MAX_VALUE;
	static final long PLENTY_NANOS = 120_000_000_000L;
	static final int LUMBRIDGE = Packed.of(3222, 3218, 0);
	static final int GRAND_EXCHANGE = Packed.of(3164, 3487, 0);
	static final int SLAYER_TOWER = Packed.of(3428, 3533, 0);
	static final int SMOKE_DUNGEON = Packed.of(3179, 9362, 0);
	static final int NOWHERE = Packed.of(1, 1, 0);

	static WorldMap map;
	static TransportTable table;
	static Set<Transport> all;
	static Set<Transport> none = Collections.emptySet();
	static List<Case> cases;

	/** One search: where from, where to, and every limit it runs under. */
	static final class Case
	{
		final String name;
		final Set<Transport> usable;
		final int start;
		final int goal;
		final int limit;
		final boolean avoidWilderness;
		final int maxCost;

		Case(String name, Set<Transport> usable, int start, int goal, int limit, boolean avoidWilderness, int maxCost)
		{
			this.name = name;
			this.usable = usable;
			this.start = start;
			this.goal = goal;
			this.limit = limit;
			this.avoidWilderness = avoidWilderness;
			this.maxCost = maxCost;
		}

		ReferenceSearch.Found reference()
		{
			return ReferenceSearch.find(map, table, usable, start, goal, limit, System.nanoTime() + PLENTY_NANOS, avoidWilderness, maxCost);
		}

		ReferenceSearch.Found with(SearchBuffers buffers)
		{
			return ReferenceSearch.Found.of(Router.find(map, table, usable, start, goal, limit, System.nanoTime() + PLENTY_NANOS, avoidWilderness, maxCost, buffers));
		}
	}

	@BeforeClass
	public static void load()
	{
		map = WorldMap.load();
		table = TransportTable.load();
		all = new HashSet<>(table.all());
		cases = Arrays.asList(
			new Case("across Lumbridge", all, LUMBRIDGE, Packed.of(3210, 3210, 0), 200_000, false, ANY_COST),
			new Case("into the Catacombs through the statue", all, Packed.of(1643, 3669, 0), Packed.of(1666, 10052, 0), 300_000, false, ANY_COST),
			new Case("down the Smokey well", all, Packed.of(3359, 2971, 0), SMOKE_DUNGEON, 400_000, false, ANY_COST),
			new Case("a solid fairy ring beside you", all, Packed.of(2409, 4434, 0), Packed.of(3426, 3017, 0), 120_000, false, ANY_COST),
			new Case("nowhere to go, stopped by the limit", none, LUMBRIDGE, NOWHERE, 2_000, false, ANY_COST),
			new Case("Grand Exchange to the Slayer Tower", all, GRAND_EXCHANGE, SLAYER_TOWER, 300_000, true, ANY_COST),
			new Case("the same on foot only", none, GRAND_EXCHANGE, SLAYER_TOWER, 300_000, false, ANY_COST),
			new Case("a walk no longer than a hundred tiles", all, GRAND_EXCHANGE, Packed.of(3212, 3424, 0), 300_000, true, Planner.NEAR_TILES + 1),
			new Case("a cost cap that is too tight", all, LUMBRIDGE, Packed.of(3100, 3250, 0), 300_000, false, 40),
			new Case("up a ladder to another floor", all, Packed.of(3428, 3533, 0), Packed.of(3427, 9943, 3), 300_000, false, ANY_COST),
			new Case("from inside something solid", all, solidTileNear(3222, 3218), Packed.of(3235, 3225, 0), 50_000, false, ANY_COST),
			new Case("a far pin, stopped by a small limit", all, LUMBRIDGE, SMOKE_DUNGEON, 5_000, true, ANY_COST),
			new Case("the start is the goal", all, LUMBRIDGE, LUMBRIDGE, 1_000, false, ANY_COST),
			new Case("a limit of one tile", all, LUMBRIDGE, SLAYER_TOWER, 1, false, ANY_COST));
	}

	/** A tile that cannot be stood on with somewhere to step to beside it: where you are when standing in a doorway or on an object. */
	private static int solidTileNear(int x, int y)
	{
		for (int d = 1; d < 30; d++)
		{
			for (int dx = -d; dx <= d; dx++)
			{
				for (int dy = -d; dy <= d; dy++)
				{
					int tile = Packed.of(x + dx, y + dy, 0);
					if (map.isBlocked(tile) && map.neighbours(tile).length > 0)
					{
						return tile;
					}
				}
			}
		}
		throw new IllegalStateException("no solid tile near " + x + " " + y);
	}

	@Test
	public void sharedBuffersGiveTheRoutesOfNewOnes()
	{
		SearchBuffers shared = new SearchBuffers();
		List<ReferenceSearch.Found> expected = new ArrayList<>();
		for (Case c : cases)
		{
			ReferenceSearch.Found reference = c.reference();
			expected.add(reference);
			assertEquals(c.name + ", new buffers", reference, c.with(new SearchBuffers()));
			assertEquals(c.name + ", shared buffers", reference, c.with(shared));
		}
		// again in the other order, each search now following a different one
		for (int i = cases.size() - 1; i >= 0; i--)
		{
			assertEquals(cases.get(i).name + ", shared buffers, second time", expected.get(i), cases.get(i).with(shared));
		}
		// and the same search twice in a row
		for (int i = 0; i < cases.size(); i += 3)
		{
			assertEquals(cases.get(i).name + ", twice over", expected.get(i), cases.get(i).with(shared));
			assertEquals(cases.get(i).name + ", twice over", expected.get(i), cases.get(i).with(shared));
		}
	}

	@Test
	public void aSearchStoppedByItsLimitLeavesNothingBehind()
	{
		SearchBuffers shared = new SearchBuffers();
		Router.Route cut = Router.find(map, table, all, GRAND_EXCHANGE, SMOKE_DUNGEON, 30_000, System.nanoTime() + PLENTY_NANOS, true, ANY_COST, shared);
		assertFalse(cut.reached);
		assertEquals("the search ran into its limit", 30_001, shared.expanded);
		for (Case c : cases)
		{
			assertEquals(c.name + ", after a search stopped by its limit", c.with(new SearchBuffers()), c.with(shared));
		}
	}

	@Test
	public void aCancelledSearchLeavesNothingBehind()
	{
		SearchBuffers shared = new SearchBuffers();
		// the route service cancels a search by interrupting its thread; the search notices within 1024 tiles
		Thread.currentThread().interrupt();
		try
		{
			Router.Route cut = Router.find(map, table, all, GRAND_EXCHANGE, SMOKE_DUNGEON, 1_500_000, System.nanoTime() + PLENTY_NANOS, true, ANY_COST, shared);
			assertFalse(cut.reached);
			assertEquals(1024, shared.expanded);
		}
		finally
		{
			assertTrue("the search leaves the interrupt for its caller to see", Thread.interrupted());
		}
		for (Case c : cases)
		{
			assertEquals(c.name + ", after a cancelled search", c.with(new SearchBuffers()), c.with(shared));
		}
	}

	@Test
	public void aSearchOutOfTimeLeavesNothingBehind()
	{
		SearchBuffers shared = new SearchBuffers();
		Router.Route cut = Router.find(map, table, all, GRAND_EXCHANGE, SMOKE_DUNGEON, 1_500_000, System.nanoTime() - 1, true, ANY_COST, shared);
		assertFalse(cut.reached);
		assertEquals(1024, shared.expanded);
		for (Case c : cases)
		{
			assertEquals(c.name + ", after a search that ran out of time", c.with(new SearchBuffers()), c.with(shared));
		}
	}

	@Test
	public void aRouteKeepsNothingOfTheBuffers()
	{
		SearchBuffers shared = new SearchBuffers();
		Router.Route first = Router.find(map, table, all, GRAND_EXCHANGE, SLAYER_TOWER, 300_000, System.nanoTime() + PLENTY_NANOS, true, ANY_COST, shared);
		assertTrue(first.reached);
		List<Integer> tiles = new ArrayList<>(first.tiles);
		int transports = first.steps.size();
		// the same ground searched again, towards other places, over the first route's tiles
		Router.find(map, table, none, SLAYER_TOWER, GRAND_EXCHANGE, 300_000, System.nanoTime() + PLENTY_NANOS, false, ANY_COST, shared);
		Router.find(map, table, all, GRAND_EXCHANGE, LUMBRIDGE, 300_000, System.nanoTime() + PLENTY_NANOS, false, ANY_COST, shared);
		Router.find(map, table, all, GRAND_EXCHANGE, NOWHERE, 100_000, System.nanoTime() + PLENTY_NANOS, false, ANY_COST, shared);
		shared.release();
		assertEquals(tiles, first.tiles);
		assertEquals(transports, first.steps.size());
		for (int i = 0; i < tiles.size(); i++)
		{
			assertEquals(i, first.indexOf(tiles.get(i)));
		}
		assertEquals((int) tiles.get(tiles.size() - 1), first.end());
	}

	@Test
	public void plansWithSharedBuffersMatchPlansWithNewOnes()
	{
		Planner.Landing pollnivneach = new Planner.Landing("Fairy ring DLQ", "fairy rings", Packed.of(3359, 2971, 0), 10);
		Planner.Landing nearby = new Planner.Landing("Nearby ring", "fairy rings", Packed.of(3215, 3212, 0), 10);
		Object[][] plans = {
			{LUMBRIDGE, SMOKE_DUNGEON, Arrays.asList(pollnivneach), 300_000},
			{Packed.of(3170, 3490, 0), Packed.of(2461, 3444, 0), Collections.emptyList(), 300_000},
			{Packed.of(2409, 4434, 0), Packed.of(3426, 3017, 0), Collections.emptyList(), 300_000},
			{LUMBRIDGE, Packed.of(3100, 3250, 0), Collections.singletonList(nearby), 300_000},
			{LUMBRIDGE, Packed.of(3215, 3212, 0), Collections.singletonList(nearby), 100_000},
			{GRAND_EXCHANGE, SLAYER_TOWER, Arrays.asList(pollnivneach, nearby), 150_000},
			// fewer tiles than a ride search takes on its own: the plan's limit holds for those too
			{GRAND_EXCHANGE, SLAYER_TOWER, Collections.emptyList(), 40_000},
		};
		SearchBuffers shared = new SearchBuffers();
		for (int round = 0; round < 2; round++)
		{
			for (Object[] p : plans)
			{
				@SuppressWarnings("unchecked")
				List<Planner.Landing> landings = (List<Planner.Landing>) p[2];
				Planner.Plan fresh = Planner.plan(map, table, all, (int) p[0], (int) p[1], landings, true, (int) p[3], PLENTY_NANOS, 200);
				Planner.Plan reused = Planner.plan(map, table, all, (int) p[0], (int) p[1], landings, true, (int) p[3], PLENTY_NANOS, 200, shared);
				String what = "plan from " + p[0] + " to " + p[1];
				assertEquals(what, fresh.ticks, reused.ticks);
				assertEquals(what, fresh.start, reused.start);
				assertEquals(what, fresh.reached(), reused.reached());
				assertEquals(what, fresh.teleport == null ? null : fresh.teleport.label, reused.teleport == null ? null : reused.teleport.label);
				assertEquals(what, ReferenceSearch.Found.of(fresh.route), ReferenceSearch.Found.of(reused.route));
				assertEquals(what, fresh.walk == null, reused.walk == null);
				if (fresh.walk != null)
				{
					assertEquals(what, ReferenceSearch.Found.of(fresh.walk), ReferenceSearch.Found.of(reused.walk));
				}
			}
		}
	}

	@Test
	public void theStepsFromATileAreTheMapsOwn()
	{
		int[] out = new int[8];
		int[][] corners = {{3200, 3200}, {3136, 3456}, {2880, 9792}, {3392, 3520}, {1600, 3648}, {2368, 4416}};
		for (int[] c : corners)
		{
			for (int z = 0; z < 4; z++)
			{
				for (int x = c[0] - 2; x < c[0] + 66; x++)
				{
					for (int y = c[1] - 2; y < c[1] + 66; y++)
					{
						int n = Router.neighbours(map, x, y, z, out);
						assertArrayEquals("steps from " + x + " " + y + " " + z, map.neighbours(Packed.of(x, y, z)), Arrays.copyOf(out, n));
					}
				}
			}
		}
		Random random = new Random(811);
		for (int i = 0; i < 200_000; i++)
		{
			int x = random.nextInt(4400);
			int y = random.nextInt(13200);
			int z = random.nextInt(4);
			int n = Router.neighbours(map, x, y, z, out);
			assertArrayEquals("steps from " + x + " " + y + " " + z, map.neighbours(Packed.of(x, y, z)), Arrays.copyOf(out, n));
		}
		for (int[] edge : new int[][]{{0, 0}, {0, 3200}, {3200, 0}, {32767, 32767}, {32767, 3200}, {3200, 32767}})
		{
			int n = Router.neighbours(map, edge[0], edge[1], 0, out);
			assertArrayEquals(map.neighbours(Packed.of(edge[0], edge[1], 0)), Arrays.copyOf(out, n));
		}
	}

	@Test
	public void aStepCanBeWalkedBack()
	{
		int[][] from = {{3222, 3218, 0}, {3200, 6400, 2}, {0, 0, 0}, {32767, 32767, 3}, {0, 32767, 1}, {16, 15, 0}};
		Set<Byte> seen = new HashSet<>();
		for (int[] f : from)
		{
			int tile = Packed.of(f[0], f[1], f[2]);
			for (int dx = -1; dx <= 1; dx++)
			{
				for (int dy = -1; dy <= 1; dy++)
				{
					if (dx == 0 && dy == 0)
					{
						continue;
					}
					int to = Packed.of(f[0] + dx, f[1] + dy, f[2]);
					byte step = Router.step(tile, to);
					assertTrue(step >= 1 && step <= 9 && step != SearchBuffers.START && step != SearchBuffers.RIDE);
					assertEquals(tile, Router.stepBack(to, step));
					seen.add(step);
				}
			}
		}
		assertEquals(8, seen.size());
	}

	@Test
	public void everyTileWithATransportOrBesideASolidStopIsMarked()
	{
		SearchBuffers buffers = new SearchBuffers();
		buffers.begin(map, table);
		int leaving = 0;
		int beside = 0;
		Set<Integer> checked = new HashSet<>();
		for (Transport t : table.all())
		{
			// every tile within two steps of a transport: the only places a mark can be, or be missing
			for (int dx = -2; dx <= 2; dx++)
			{
				for (int dy = -2; dy <= 2; dy++)
				{
					int tile = Packed.of(Packed.x(t.origin) + dx, Packed.y(t.origin) + dy, Packed.plane(t.origin));
					if (!checked.add(tile))
					{
						continue;
					}
					int want = expectedMark(tile);
					assertEquals("mark of " + Packed.toWorld(tile), want, buffers.mark(tile));
					leaving += (want & SearchBuffers.LEAVES) != 0 ? 1 : 0;
					beside += (want & SearchBuffers.BESIDE_SOLID) != 0 ? 1 : 0;
				}
			}
		}
		assertTrue(leaving > 3000);
		assertTrue("the Zanaris ring is solid, for one", beside >= 8);
		Random random = new Random(7);
		for (int i = 0; i < 100_000; i++)
		{
			int tile = Packed.of(1024 + random.nextInt(3200), 1200 + random.nextInt(11600), random.nextInt(4));
			assertEquals(expectedMark(tile), buffers.mark(tile));
		}
		// a table with one more transport is a different table: the marks are made again for it
		Transport extra = new Transport(LUMBRIDGE, GRAND_EXCHANGE, "Test", "Carpet", -1, 3, "", Collections.emptyMap(), Collections.emptySet(), Collections.emptyList(), Collections.emptyList(), false, Transport.Kind.LEARNED);
		assertEquals(0, buffers.mark(LUMBRIDGE) & SearchBuffers.LEAVES);
		buffers.begin(map, table.withAdded(Collections.singletonList(extra)));
		assertEquals(SearchBuffers.LEAVES, buffers.mark(LUMBRIDGE) & SearchBuffers.LEAVES);
		buffers.begin(map, table);
		assertEquals(0, buffers.mark(LUMBRIDGE) & SearchBuffers.LEAVES);
	}

	/** What the search did for every tile before the marks: ask the table about it and about each solid tile around it. */
	private static int expectedMark(int tile)
	{
		int want = table.from(tile).isEmpty() ? 0 : SearchBuffers.LEAVES;
		for (int dx = -1; dx <= 1; dx++)
		{
			for (int dy = -1; dy <= 1; dy++)
			{
				int adj = Packed.of(Packed.x(tile) + dx, Packed.y(tile) + dy, Packed.plane(tile));
				if ((dx != 0 || dy != 0) && map.isBlocked(adj) && (table.isStop(adj) || !table.from(adj).isEmpty()))
				{
					want |= SearchBuffers.BESIDE_SOLID;
				}
			}
		}
		return want;
	}

	@Test
	public void aLearnedTransportIsUsedAtOnce()
	{
		// the route service swaps in a new table when a transport is learned; searches with the same buffers must see it
		SearchBuffers shared = new SearchBuffers();
		Case walk = new Case("walk", all, LUMBRIDGE, GRAND_EXCHANGE, 300_000, true, ANY_COST);
		ReferenceSearch.Found walked = walk.with(shared);
		assertTrue(walked.reached);
		Transport carpet = new Transport(LUMBRIDGE, GRAND_EXCHANGE, "Ride", "Carpet", -1, 3, "", Collections.emptyMap(), Collections.emptySet(), Collections.emptyList(), Collections.emptyList(), false, Transport.Kind.LEARNED);
		TransportTable more = table.withAdded(Collections.singletonList(carpet));
		Set<Transport> usable = new HashSet<>(all);
		usable.add(carpet);
		Router.Route ridden = Router.find(map, more, usable, LUMBRIDGE, GRAND_EXCHANGE, 300_000, System.nanoTime() + PLENTY_NANOS, true, ANY_COST, shared);
		assertTrue(ridden.reached);
		assertEquals(3, ridden.cost);
		assertEquals(1, ridden.steps.size());
		assertEquals(carpet, ridden.steps.get(0).transport);
		assertEquals(ReferenceSearch.find(map, more, usable, LUMBRIDGE, GRAND_EXCHANGE, 300_000, System.nanoTime() + PLENTY_NANOS, true, ANY_COST), ReferenceSearch.Found.of(ridden));
		assertEquals("and the old table still gives the walk", walked, walk.with(shared));
	}

	@Test
	public void buffersAreKeptBetweenSearchesAndLetGoOnRelease()
	{
		SearchBuffers buffers = new SearchBuffers();
		assertEquals("new buffers hold nothing", 0, buffers.heldBytes());
		Case far = cases.get(5);
		ReferenceSearch.Found first = far.with(buffers);
		long held = buffers.heldBytes();
		assertTrue("a search of 300,000 tiles holds megabytes, not tens of them", held > 500_000 && held < 16_000_000);
		assertEquals(first, far.with(buffers));
		assertEquals("the same search again needs nothing more", held, buffers.heldBytes());
		cases.get(0).with(buffers);
		assertEquals("a small search gives nothing back", held, buffers.heldBytes());
		buffers.release();
		assertEquals(0, buffers.heldBytes());
		assertEquals("and a search after a release starts over", first, far.with(buffers));
		assertEquals(held, buffers.heldBytes());
	}

	@Test
	public void aRideIsRememberedWithTheTileItWasTakenFrom()
	{
		SearchBuffers buffers = new SearchBuffers();
		buffers.begin(map, table);
		Transport first = table.all().get(0);
		Transport second = table.all().get(1);
		assertNull(buffers.rideTo(LUMBRIDGE));
		for (int i = 0; i < 100; i++)
		{
			buffers.rode(LUMBRIDGE + i, i % 2 == 0 ? first : second, GRAND_EXCHANGE + i);
		}
		buffers.rode(LUMBRIDGE, second, SLAYER_TOWER);
		assertEquals(second, buffers.rideTo(LUMBRIDGE));
		assertEquals(SLAYER_TOWER, buffers.rideFrom(LUMBRIDGE));
		assertEquals(second, buffers.rideTo(LUMBRIDGE + 99));
		assertEquals(GRAND_EXCHANGE + 99, buffers.rideFrom(LUMBRIDGE + 99));
		buffers.begin(map, table);
		assertNull(buffers.rideTo(LUMBRIDGE));
		assertNotNull(buffers.open());
	}
}
