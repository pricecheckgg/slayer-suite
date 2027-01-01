package com.slayersuite.route;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Skill;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Routes for an account that meets nothing: every skill at level 1, no quest done, every varbit
 * and varplayer at zero, no fairy rings. What the tables ask for must keep it off the rides.
 */
public class ClosedRoutesTest
{
	static WorldMap map;
	static TransportTable table;
	static Set<Transport> open;

	@BeforeClass
	public static void load()
	{
		map = WorldMap.load();
		table = TransportTable.load();
		// the choice the route service makes on the client thread, for that account
		open = new HashSet<>();
		for (Transport t : table.all())
		{
			boolean met = !t.needsItems && t.quests.isEmpty() && t.kind != Transport.Kind.FAIRY_RING;
			for (Map.Entry<Skill, Integer> e : t.skills.entrySet())
			{
				met &= e.getValue() <= 1;
			}
			for (Transport.VarCheck c : t.varbits)
			{
				met &= c.holds(0);
			}
			for (Transport.VarCheck c : t.varplayers)
			{
				met &= c.holds(0);
			}
			if (met)
			{
				open.add(t);
			}
		}
	}

	@Test
	public void noTreeGliderOrQuetzalIsOpenWithoutItsQuest()
	{
		for (Transport.Kind kind : new Transport.Kind[]{Transport.Kind.SPIRIT_TREE, Transport.Kind.GLIDER, Transport.Kind.QUETZAL})
		{
			assertFalse(table.stops(kind).isEmpty());
			for (Transport stop : table.stops(kind))
			{
				assertFalse(stop.toString(), open.contains(stop));
			}
		}
	}

	@Test
	public void theGrandExchangeTreeIsNotRiddenWithoutTreeGnomeVillage()
	{
		// with every transport allowed this is a 13 tick ride; without the quests it is a long way round or nothing
		Planner.Plan p = Planner.plan(map, table, open, Packed.of(3170, 3490, 0), Packed.of(2461, 3444, 0), Collections.emptyList(), false, 800_000, 10_000_000_000L);
		for (Router.Step s : p.route.steps)
		{
			assertTrue(s.transport.toString(), open.contains(s.transport));
			assertFalse(s.transport.toString(), s.transport.kind.network());
		}
		assertTrue(!p.reached() || p.ticks > 100);
	}

	@Test
	public void aTreeThatMayNotBePlantedIsNotRiddenTo()
	{
		// every quest done, no fairy rings: the Grand Exchange to the Asgarnian Ice Dungeon used to ride to the
		// patch at Port Sarim, planted or not
		Set<Transport> quested = new HashSet<>();
		for (Transport t : table.all())
		{
			if (!t.needsItems && t.kind != Transport.Kind.FAIRY_RING)
			{
				quested.add(t);
			}
		}
		Planner.Plan p = Planner.plan(map, table, quested, Packed.of(3170, 3490, 0), Packed.of(3007, 9550, 0), Collections.emptyList(), false, 800_000, 10_000_000_000L);
		assertTrue(p.reached());
		for (Router.Step s : p.route.steps)
		{
			int x = Packed.x(s.transport.destination);
			int y = Packed.y(s.transport.destination);
			assertFalse(s.transport.toString(), s.transport.kind == Transport.Kind.SPIRIT_TREE && x >= 3058 && x <= 3062 && y >= 3256 && y <= 3260);
		}
	}
}
