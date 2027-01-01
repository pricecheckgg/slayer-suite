package com.slayersuite.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.junit.BeforeClass;
import org.junit.Test;

/** Teleport to Boat as a landing: a boat moored in the Wyrmscraig Cavern puts you a few tiles from Mortimer. */
public class BoatLandingPlanTest
{
	static WorldMap map;
	static TransportTable table;
	static Set<Transport> all;
	/** Where you step off at the cavern's mooring point, and where Mortimer stands (data/moorings.tsv, data/masters.tsv). */
	static final int CAVERN_MOORING = Packed.of(2583, 8605, 0);
	static final int MORTIMER = Packed.of(2589, 8614, 0);

	@BeforeClass
	public static void load()
	{
		map = WorldMap.load();
		table = TransportTable.load();
		all = new HashSet<>(table.all());
	}

	@Test
	public void fromTheSlayerTowerTheBoatIsTheWayToMortimer()
	{
		Planner.Landing boat = new Planner.Landing("Teleport to Boat", "spell", CAVERN_MOORING, 10);
		int outsideTheTower = Packed.of(3428, 3537, 0);
		Planner.Plan p = Planner.plan(map, table, all, outsideTheTower, Router.walkableNear(map, MORTIMER), Collections.singletonList(boat), true, 800_000, 3_000_000_000L);
		assertTrue("no way to Mortimer", p.reached());
		assertNotNull("the walk was preferred over the boat", p.teleport);
		assertEquals("Teleport to Boat", p.teleport.label);
		assertTrue("the boat should leave a short walk, not " + p.ticks + " ticks", p.ticks < 60);
	}
}
