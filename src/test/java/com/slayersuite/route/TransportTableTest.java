package com.slayersuite.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import org.junit.BeforeClass;
import org.junit.Test;

public class TransportTableTest
{
	static final String HEADER = "# Origin\tDestination\tmenuOption menuTarget objectID\tSkills\tItems\tQuests\tVarbits\tVarPlayers\tDuration\tDisplay info";
	static TransportTable table;

	@BeforeClass
	public static void load()
	{
		table = TransportTable.load();
	}

	/** Reads a table written out in the test. */
	static List<Transport> read(Transport.Kind kind, List<String> doubts, String... lines)
	{
		String text = String.join("\n", lines) + "\n";
		return TransportTable.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), kind, doubts);
	}

	/** One door from 100 100 0 to 200 200 0 with these requirement cells, read as a table of its own. */
	static Transport door(List<String> doubts, String skills, String items, String quests, String varbits, String varplayers)
	{
		List<Transport> rows = read(Transport.Kind.OBJECT, doubts, HEADER,
			"100 100 0\t200 200 0\tOpen Door 1\t" + skills + "\t" + items + "\t" + quests + "\t" + varbits + "\t" + varplayers + "\t2\t");
		assertEquals(1, rows.size());
		return rows.get(0);
	}

	static Transport at(List<Transport> stops, int x, int y, int plane)
	{
		for (Transport t : stops)
		{
			if (t.origin == Packed.of(x, y, plane))
			{
				return t;
			}
		}
		throw new AssertionError("no stop at " + x + " " + y + " " + plane);
	}

	@Test
	public void theCatacombsStatueIsATransport()
	{
		Transport statue = null;
		for (Transport t : table.from(Packed.of(1639, 3673, 0)))
		{
			if ("Statue".equals(t.name))
			{
				statue = t;
			}
		}
		assertNotNull(statue);
		assertEquals("Investigate", statue.action);
		assertEquals(27785, statue.objectId);
		assertEquals(Packed.of(1666, 10050, 0), statue.destination);
		assertEquals(2, statue.duration);
		assertFalse(statue.needsItems);
		assertEquals("Investigate Statue", statue.label());
	}

	@Test
	public void tablesAreLargeAndShortcutsCarryAgilityLevels()
	{
		assertTrue(table.size() > 9000);
		int shortcuts = 0;
		for (Transport t : table.all())
		{
			if (t.kind == Transport.Kind.SHORTCUT)
			{
				shortcuts++;
				assertTrue(t.skills.getOrDefault(Skill.AGILITY, 0) >= 1);
			}
		}
		assertTrue(shortcuts > 900);
	}

	@Test
	public void rowsLeftOutOfRoutesAreFew()
	{
		int out = 0;
		for (Transport t : table.all())
		{
			if (t.needsItems)
			{
				out++;
			}
		}
		assertTrue(out + " of " + table.size(), out > 100 && out < table.size() / 10);
	}

	@Test
	public void theBundledTablesHoldNothingTheReaderCannotCheck()
	{
		// a new column, skill, quest or kind of condition upstream closes its rows and shows up here
		List<String> doubts = new ArrayList<>();
		TransportTable.load(doubts);
		assertTrue(String.join("\n", doubts), doubts.isEmpty());
	}

	@Test
	public void requirementsTheReaderKnowsAreRead()
	{
		List<String> doubts = new ArrayList<>();
		Transport t = door(doubts, "70 Agility;50 Sailing;Max Slayer;60 agility", "", "Dragon Slayer I;The Grand Tree", "4070=0;10032>0;55<3", "4182&256");
		assertFalse(t.needsItems);
		assertEquals(70, (int) t.skills.get(Skill.AGILITY));
		assertEquals(50, (int) t.skills.get(Skill.SAILING));
		assertEquals(99, (int) t.skills.get(Skill.SLAYER));
		assertEquals(3, t.skills.size());
		assertTrue(t.quests.contains(Quest.DRAGON_SLAYER_I) && t.quests.contains(Quest.THE_GRAND_TREE) && t.quests.size() == 2);
		assertEquals(3, t.varbits.size());
		assertEquals(4070, t.varbits.get(0).id);
		assertTrue(t.varbits.get(0).holds(0) && !t.varbits.get(0).holds(1));
		assertTrue(t.varbits.get(1).holds(1) && !t.varbits.get(1).holds(0));
		assertTrue(t.varbits.get(2).holds(2) && !t.varbits.get(2).holds(3));
		assertEquals(1, t.varplayers.size());
		assertTrue(t.varplayers.get(0).holds(256 | 1) && !t.varplayers.get(0).holds(255));
		assertTrue(doubts.toString(), doubts.isEmpty());
		assertFalse(door(doubts, "", "", "", "", "").needsItems);
		assertTrue(doubts.toString(), doubts.isEmpty());
	}

	@Test
	public void aRequirementTheReaderCannotCheckClosesTheRow()
	{
		String[][] unreadable = {
			// total level, combat level, quest points and music tracks are not read by the route service
			{"2000 Total level", "", "", "", ""},
			{"100 Combat level", "", "", "", ""},
			{"Max Quest", "", "", "", ""},
			{"Max Music", "", "", "", ""},
			// a skill the client does not name, and levels that are not levels
			{"70 Agilty", "", "", "", ""},
			{"70 Agility;50 Piloting", "", "", "", ""},
			{"seventy Agility", "", "", "", ""},
			{"70", "", "", "", ""},
			{"-1 Agility", "", "", "", ""},
			// a quest the client does not name
			{"", "", "A Quest Nobody Wrote", "", ""},
			{"", "", "Dragon Slayer I;dragon slayer ii", "", ""},
			// upstream's cooldown check, and conditions that are not id, sign, value
			{"", "", "", "892@30", ""},
			{"", "", "", "4070=0;892@30", ""},
			{"", "", "", "4070!0", ""},
			{"", "", "", "4070", ""},
			{"", "", "", "abc=1", ""},
			{"", "", "", "4070=", ""},
			{"", "", "", "4070=99999999999", ""},
			{"", "", "", "", "888@20"},
			{"", "", "", "", "1 = one"},
		};
		for (String[] cells : unreadable)
		{
			List<String> doubts = new ArrayList<>();
			Transport t = door(doubts, cells[0], cells[1], cells[2], cells[3], cells[4]);
			assertTrue(String.join(" | ", cells), t.needsItems);
			assertEquals(String.join(" | ", cells), 1, doubts.size());
		}
	}

	@Test
	public void aValueInAColumnTheReaderDoesNotKnowClosesTheRow()
	{
		List<String> doubts = new ArrayList<>();
		List<Transport> rows = read(Transport.Kind.OBJECT, doubts,
			"# Origin\tDestination\tmenuOption menuTarget objectID\tSkills\tWilderness level\tQuests\tShip\tDuration",
			"100 100 0\t200 200 0\tOpen Door 1\t\t\t\t\t2",
			"101 100 0\t200 200 0\tOpen Door 1\t\t20\t\t\t2",
			"102 100 0\t200 200 0\tOpen Door 1\t\t\t\tSloop\t2",
			"103 100 0\t200 200 0\tOpen Door 1\t\t \t\t\t2",
			"104 100 0\t200 200 0\tOpen Door 1\t\t\t\t\t2\tsomething",
			"105 100 0\t200 200 0\tOpen Door 1\t\t\t\t\t2\t");
		assertEquals(6, rows.size());
		assertFalse(rows.get(0).needsItems);
		assertTrue(rows.get(1).needsItems);
		assertTrue(rows.get(2).needsItems);
		assertFalse(rows.get(3).needsItems);
		assertTrue(rows.get(4).needsItems);
		assertFalse(rows.get(5).needsItems);
		assertEquals(doubts.toString(), 3, doubts.size());
		assertTrue(doubts.get(0).contains("line 3") && doubts.get(0).contains("Wilderness level"));
		assertTrue(doubts.get(1).contains("line 4") && doubts.get(1).contains("Ship"));
		assertTrue(doubts.get(2).contains("line 6"));
		// the same column twice: the second is not read, so a value in it closes the row
		rows = read(Transport.Kind.OBJECT, doubts,
			"# Origin\tDestination\tmenuOption menuTarget objectID\tQuests\tQuests",
			"100 100 0\t200 200 0\tOpen Door 1\tDragon Slayer I\t",
			"100 100 0\t200 200 0\tOpen Door 1\tDragon Slayer I\tThe Grand Tree");
		assertFalse(rows.get(0).needsItems);
		assertTrue(rows.get(1).needsItems);
	}

	@Test
	public void itemsCloseTheRowUnlessCoinsPayForIt()
	{
		List<String> doubts = new ArrayList<>();
		for (String coins : new String[]{"COINS=30", "coins=30", "SHANTAY_PASS=1|COINS=5", "COINS=10||UNLOCK_KARAMJA_ELITE=1", "COINS=5 & COINS=10"})
		{
			assertFalse(coins, door(doubts, "", coins, "", "", "").needsItems);
		}
		String[] carried = {
			"ROPE=1", "995=30", "COINS=10&&ROPE=1", "COINS=10&ROPE=1|SPADE=1",
			// a quantity of zero: the item must not be carried
			"SKAVID_MAP=0", "HEADSLOT=0&CAPESLOT=0", "COINS=0",
			// account state upstream keeps with the items, and coins taken from the bank
			"ECTOTOKEN=25|UNLOCK_DRAGONTOOTH=1", "UNLOCK_SPELLBOOK_SWAP=1", "BANK_COINS=4125",
			// not an item and a quantity
			"COINS", "COINS=many", "&", "=",
		};
		for (String items : carried)
		{
			assertTrue(items, door(doubts, "", items, "", "", "").needsItems);
		}
		// rows that need items are expected, and are no news
		assertTrue(doubts.toString(), doubts.isEmpty());
	}

	@Test
	public void rowsWithoutTheirTilesAreNotLoaded()
	{
		List<String> doubts = new ArrayList<>();
		List<Transport> rows = read(Transport.Kind.OBJECT, doubts, HEADER,
			"100 100 0\t200 200 0\tOpen Door 1\t\t\t\t\t\t2\t",
			"\t\t\t\t\t\t\t\t\t",
			"",
			"# a heading",
			"100 100 0\t\tOpen Door 1\t\t\t\t\t\t2\t",
			"\t200 200 0\tOpen Door 1\t\t\t\t\t\t2\t",
			"100 100\t200 200 0\tOpen Door 1\t\t\t\t\t\t2\t",
			"100 100 0\t200 x 0\tOpen Door 1\t\t\t\t\t\t2\t");
		assertEquals(1, rows.size());
		assertEquals(doubts.toString(), 2, doubts.size());
		assertTrue(doubts.get(0).contains("line 8") && doubts.get(1).contains("line 9"));
	}

	@Test
	public void aStopCarriesWhatLandingOnItTakes()
	{
		List<String> doubts = new ArrayList<>();
		List<Transport> stops = read(Transport.Kind.SPIRIT_TREE, doubts,
			"# Origin\tDestination\tmenuOption menuTarget objectID\tSkills\tQuests\tDuration\tDisplay info\tVarbits",
			"# Village\t(a note upstream keeps beside the name)\t\t\t\t\t\t",
			"100 100 0\t\tTravel Spirit tree 1\t\t\t\t\t",
			"102 103 0\t\tTravel Spirit tree 1\t\t\t\t\t",
			"# Stronghold",
			"300 300 0\t\tTravel Spirit tree 2\t\tThe Grand Tree\t\t\t7=1",
			"# Too far from its landing",
			"306 300 1\t\tTravel Spirit tree 2\t\t\t\t\t",
			"# Village",
			"\t101 98 0\t\t\tTree Gnome Village\t3\t1: Village\t",
			"# Stronghold, once visited",
			"\t300 305 2\t\t30 Farming\tTree Gnome Village\t3\t2: Stronghold\t19573=1",
			"# A landing with no way back",
			"\t900 900 0\t\t\t\t3\t9: Nowhere\t");
		assertEquals(4, stops.size());
		Transport village = at(stops, 100, 100, 0);
		assertFalse(village.needsItems);
		assertTrue(village.quests.contains(Quest.TREE_GNOME_VILLAGE) && village.quests.size() == 1);
		assertEquals("Village", village.display);
		assertEquals(village.origin, village.destination);
		assertTrue(at(stops, 102, 103, 0).quests.contains(Quest.TREE_GNOME_VILLAGE));
		// five tiles apart, whatever the floor, is still the same stop
		Transport stronghold = at(stops, 300, 300, 0);
		assertFalse(stronghold.needsItems);
		assertTrue(stronghold.quests.contains(Quest.TREE_GNOME_VILLAGE) && stronghold.quests.contains(Quest.THE_GRAND_TREE));
		assertEquals(30, (int) stronghold.skills.get(Skill.FARMING));
		assertEquals(2, stronghold.varbits.size());
		assertEquals("Stronghold", stronghold.display);
		assertEquals(6, stronghold.duration);
		// six tiles is another place: nothing lands there, so the planner must not ride to it
		assertTrue(at(stops, 306, 300, 1).needsItems);
		assertEquals(doubts.toString(), 1, doubts.size());
		assertTrue(doubts.get(0).contains("306 300 1"));
		// a ride asks for what both its stops ask
		Transport ride = Transport.ride(village, stronghold);
		assertTrue(ride.quests.contains(Quest.THE_GRAND_TREE) && ride.quests.contains(Quest.TREE_GNOME_VILLAGE));
		assertEquals(2, ride.varbits.size());
		assertFalse(ride.needsItems);
		assertTrue(Transport.ride(village, at(stops, 306, 300, 1)).needsItems);
	}

	@Test
	public void aLandingTheReaderCannotCheckClosesItsStop()
	{
		List<String> doubts = new ArrayList<>();
		List<Transport> stops = read(Transport.Kind.QUETZAL, doubts,
			"# Origin\tDestination\tmenuOption menuTarget objectID\tQuests\tDuration\tDisplay info\tVarPlayers\tBoat",
			"100 100 0\t\tTravel Renu 13350\tTwilight's Promise\t6\t\t",
			"200 200 0\t\tTravel Renu 13350\tTwilight's Promise\t6\t\t",
			"300 300 0\t\tTravel Renu 13350\tTwilight's Promise\t6\t\t",
			"\t100 100 0\t\tTwilight's Promise\t6\tAldarin\t",
			"\t200 200 0\t\tTwilight's Promise\t6\tKastori\t4182@16384",
			"\t300 300 0\t\tTwilight's Promise\t6\tCam Torum\t4182&32\tSkiff");
		assertEquals(3, stops.size());
		assertFalse(at(stops, 100, 100, 0).needsItems);
		assertTrue(at(stops, 200, 200, 0).needsItems);
		assertTrue(at(stops, 300, 300, 0).needsItems);
		assertEquals(doubts.toString(), 2, doubts.size());
		// a stop with no name of its own takes its landing's, so the ride says where it goes
		assertEquals("Aldarin", at(stops, 100, 100, 0).display);
		assertEquals("Renu to Aldarin", Transport.ride(at(stops, 200, 200, 0), at(stops, 100, 100, 0)).label());
	}

	@Test
	public void aRideOfItsOwnInANetworkTableIsNotLoaded()
	{
		List<String> doubts = new ArrayList<>();
		List<Transport> stops = read(Transport.Kind.GLIDER, doubts,
			"# Origin\tDestination\tmenuOption menuTarget objectID\tQuests\tDuration\tDisplay info",
			"100 100 0\t\tGlider Captain Errdo 1\tThe Grand Tree\t\t",
			"100 100 0\t500 500 0\tGlider Captain Errdo 1\tThe Grand Tree\t\t",
			"\t106 106 0\t\tThe Grand Tree\t4\tTa Quir Priw");
		assertEquals(1, stops.size());
		// gliders count six tiles as one stop
		assertFalse(stops.get(0).needsItems);
		assertEquals(1, doubts.size());
		assertTrue(doubts.get(0).contains("line 3"));
	}

	@Test
	public void aConditionWithAnUnknownSignNeverHolds()
	{
		assertFalse(new Transport.VarCheck(892, '@', 30).holds(0));
		assertFalse(new Transport.VarCheck(892, '@', 30).holds(Integer.MAX_VALUE));
		assertTrue(new Transport.VarCheck(892, '=', 30).holds(30));
	}

	@Test
	public void aRingTheWikiDoesNotListKeepsItsLandingsCode()
	{
		List<Transport> rings = TransportTable.withFairyCodes(read(Transport.Kind.FAIRY_RING, null,
			"# Origin\tDestination\tmenuOption menuTarget objectID\tSkills\tQuests\tVarbits\tDuration\tDisplay info",
			"2996 3114 0\t\tConfigure Fairy ring 29495\t\t\t\t5\t",
			"# POH fairy ring (a note, not the name of the rings under it)",
			"500 500 0\t\tConfigure Fairy ring 29495\t\t\t\t5\t",
			"600 600 0\t\tConfigure Fairy ring 29495\t\t\t\t5\t",
			"\t2996 3114 0\t\t\t\t\t5\tB K S",
			"\t500 500 0\t\t\t\t9=1\t5\tD L P",
			"\t600 600 0\t\t\t\t\t5\tA I R - D L R - D J Q - A J S"));
		assertEquals("AIQ", at(rings, 2996, 3114, 0).display);
		assertEquals("DLP", at(rings, 500, 500, 0).display);
		assertEquals(1, at(rings, 500, 500, 0).varbits.size());
		assertEquals("Fairy ring to DLP", Transport.ride(at(rings, 2996, 3114, 0), at(rings, 500, 500, 0)).label());
		assertEquals("A I R - D L R - D J Q - A J S", at(rings, 600, 600, 0).display);
	}

	@Test
	public void spiritTreesAskForTheQuestsOfTheirLandings()
	{
		List<Transport> trees = table.stops(Transport.Kind.SPIRIT_TREE);
		Transport exchange = at(trees, 3185, 3508, 0);
		assertFalse(exchange.needsItems);
		assertTrue(exchange.quests.contains(Quest.TREE_GNOME_VILLAGE));
		Transport stronghold = at(trees, 2461, 3444, 0);
		assertTrue(stronghold.quests.contains(Quest.TREE_GNOME_VILLAGE) && stronghold.quests.contains(Quest.THE_GRAND_TREE));
		assertTrue(at(trees, 3274, 6123, 0).quests.contains(Quest.SONG_OF_THE_ELVES));
		assertTrue(at(trees, 2339, 3109, 0).quests.contains(Quest.THE_PATH_OF_GLOUPHRIE));
		for (Transport t : trees)
		{
			assertFalse(t.toString(), t.quests.isEmpty());
		}
		for (Transport t : table.stops(Transport.Kind.GLIDER))
		{
			assertTrue(t.toString(), t.quests.contains(Quest.THE_GRAND_TREE));
		}
	}

	@Test
	public void aRingAndATreeThatOpenOnceVisitedAskForTheVisit()
	{
		// only the landing rows say so: Grimstone's ring and Laguna Aurorae's tree
		Transport grimstone = at(table.stops(Transport.Kind.FAIRY_RING), 2926, 10455, 0);
		assertFalse(grimstone.needsItems);
		assertEquals("DLP", grimstone.display);
		assertEquals(1, grimstone.varbits.size());
		assertEquals(19564, grimstone.varbits.get(0).id);
		assertTrue(grimstone.varbits.get(0).holds(1) && !grimstone.varbits.get(0).holds(0));
		Transport laguna = at(table.stops(Transport.Kind.SPIRIT_TREE), 1202, 2785, 0);
		assertFalse(laguna.needsItems);
		assertTrue(laguna.quests.contains(Quest.PANDEMONIUM));
		assertEquals(1, laguna.varbits.size());
		assertEquals(19573, laguna.varbits.get(0).id);
		assertTrue(laguna.varbits.get(0).holds(1) && !laguna.varbits.get(0).holds(0));
	}

	@Test
	public void chartersAskForSailingWhereTheTableDoes()
	{
		// Aldarin to Port Roberts: 50 Sailing and the port visited, at full fare and at the Cabin Fever fare
		int ships = 0;
		for (Transport t : table.from(Packed.of(1455, 2968, 0)))
		{
			if (t.kind == Transport.Kind.CHARTER && t.destination == Packed.of(1871, 3309, 0))
			{
				ships++;
				assertFalse(t.needsItems);
				assertEquals(50, (int) t.skills.get(Skill.SAILING));
				assertEquals(1, t.varbits.size());
				assertEquals(18152, t.varbits.get(0).id);
			}
		}
		assertTrue(ships >= 1);
	}

	@Test
	public void theWayIntoThePoisonWasteSewerAsksForItsQuest()
	{
		// upstream's rows and the plugin's own row for the same entrance: none may be a free way in
		int ways = 0;
		for (int y = 3100; y <= 3101; y++)
		{
			for (Transport t : table.from(Packed.of(2321, y, 0)))
			{
				if (t.destination == Packed.of(1473, 4238, 0))
				{
					ways++;
					assertTrue(t.toString(), t.quests.contains(Quest.THE_PATH_OF_GLOUPHRIE));
				}
			}
		}
		assertTrue(ways >= 3);
		// and the way out is there for anyone inside
		boolean out = false;
		for (Transport t : table.from(Packed.of(1473, 4237, 0)))
		{
			out |= t.destination == Packed.of(2321, 3100, 0) && !t.needsItems && t.quests.isEmpty();
		}
		assertTrue(out);
	}

	@Test
	public void treesAndRingsAPlayerMayNotHaveAreLeftOut()
	{
		List<Transport> trees = table.stops(Transport.Kind.SPIRIT_TREE);
		// grown in a farming patch: Port Sarim, Etceteria, Brimhaven, Hosidius, the Farming Guild
		for (int[] tile : new int[][]{{3058, 3257}, {2613, 3856}, {2800, 3203}, {1693, 3540}, {1251, 3750}})
		{
			assertTrue(at(trees, tile[0], tile[1], 0).needsItems);
		}
		// built in a house
		assertTrue(at(trees, 1858, 7051, 0).needsItems);
		assertTrue(at(table.stops(Transport.Kind.FAIRY_RING), 1858, 7051, 0).needsItems);
		// the trees that stand for everyone: the Grand Exchange, the Stronghold, the Village, Khazard, Feldip, Prifddinas, the Poison Waste
		for (int[] tile : new int[][]{{3185, 3508}, {2461, 3444}, {2542, 3170}, {2555, 3259}, {2488, 2850}, {3274, 6123}, {2339, 3109}})
		{
			assertFalse(at(trees, tile[0], tile[1], 0).needsItems);
		}
		int planted = 0;
		for (Transport t : trees)
		{
			if (t.needsItems)
			{
				planted++;
			}
		}
		assertEquals(5 * 12 + 1, planted);
		int rings = 0;
		for (Transport t : table.stops(Transport.Kind.FAIRY_RING))
		{
			if (t.needsItems)
			{
				rings++;
			}
		}
		assertEquals(1, rings);
		// a stop that is neither stays as it was
		Transport exchange = at(trees, 3185, 3508, 0);
		assertTrue(TransportTable.withoutOwned(java.util.Collections.singletonList(exchange)).get(0) == exchange);
	}

	@Test
	public void learnedTransportsJoinTheTable()
	{
		int origin = Packed.of(2300, 3100, 0);
		assertFalse(table.knows(origin, 12345));
		Transport learned = new Transport(origin, Packed.of(1500, 4300, 1), "Enter", "Sewer", 12345, 3, "",
			java.util.Collections.emptyMap(), java.util.Collections.emptySet(), java.util.Collections.emptyList(), java.util.Collections.emptyList(), false, Transport.Kind.LEARNED);
		TransportTable bigger = table.withAdded(java.util.Collections.singletonList(learned));
		assertTrue(bigger.knows(origin, 12345));
		assertEquals(table.size() + 1, bigger.size());
		assertFalse(table.knows(origin, 12345));
	}

	@Test
	public void spiritTreeStopsAreKeptApartFromEdges()
	{
		int ge = Packed.of(3185, 3508, 0);
		assertTrue(table.isStop(ge));
		assertTrue(table.from(ge).isEmpty());
		boolean geStop = false;
		boolean poisonWaste = false;
		for (Transport s : table.stops(Transport.Kind.SPIRIT_TREE))
		{
			geStop |= s.origin == ge;
			poisonWaste |= "Poison Waste".equals(s.display);
		}
		assertTrue(geStop && poisonWaste);
		assertTrue(table.stops(Transport.Kind.FAIRY_RING).size() > 40);
		assertTrue(table.networks().contains(Transport.Kind.GLIDER));
	}

	@Test
	public void fairyRingStopsCarryTheirCodeAndRidesNameIt()
	{
		Transport canifis = null;
		Transport mudskipper = null;
		for (Transport t : table.stops(Transport.Kind.FAIRY_RING))
		{
			if (t.origin == Packed.of(3447, 3470, 0))
			{
				canifis = t;
			}
			if (t.origin == Packed.of(2996, 3114, 0))
			{
				mudskipper = t;
			}
		}
		assertNotNull(canifis);
		assertNotNull(mudskipper);
		assertEquals("CKS", canifis.display);
		assertEquals("AIQ", mudskipper.display);
		assertEquals("Fairy ring to CKS", Transport.ride(mudskipper, canifis).label());
		int named = 0;
		for (Transport t : table.stops(Transport.Kind.FAIRY_RING))
		{
			if (t.display.matches("[A-D][IJKLPQRS][PQRS]"))
			{
				named++;
			}
		}
		assertTrue("only " + named + " rings carry a code", named >= 45);
	}

	@Test
	public void fairyRingsAndShipsAreThere()
	{
		int zanaris = Packed.of(2412, 4434, 0);
		assertTrue(table.isStop(zanaris));
		boolean ring = false;
		for (Transport t : table.stops(Transport.Kind.FAIRY_RING))
		{
			ring |= t.origin == zanaris;
		}
		assertTrue(ring);
		boolean ship = false;
		for (Transport t : table.from(Packed.of(3029, 3217, 0)))
		{
			ship |= t.kind == Transport.Kind.SHIP && !t.needsItems;
		}
		assertTrue(ship);
	}
}
