package com.slayersuite.readiness;

import com.google.gson.Gson;
import com.slayersuite.advisor.TravelData;
import com.slayersuite.data.ItemGroups;
import com.slayersuite.data.ItemNames;
import com.slayersuite.data.SlayerDataset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Which bank items are remembered across sessions: the same answers as the walk over every relevant name gave. */
public class RelevantNamesTest
{
	/** The names the checker remembers: teleport items, item group members and the ways home. */
	private static Set<String> relevant()
	{
		Set<String> out = new HashSet<>();
		TravelData travel = new TravelData(new Gson());
		travel.load();
		for (String n : travel.itemNames())
		{
			out.add(ItemNames.normalize(n));
		}
		SlayerDataset dataset = new SlayerDataset(new Gson());
		dataset.load();
		for (String key : dataset.getItems().keys())
		{
			ItemGroups.Group g = dataset.getItems().get(key);
			if (g != null)
			{
				for (String n : g.getNames())
				{
					out.add(ItemNames.normalize(n));
				}
			}
		}
		for (String n : new String[]{"Teleport to house", "Construction cape", "Max cape"})
		{
			out.add(ItemNames.normalize(n));
		}
		assertTrue("the data files name items worth remembering", out.size() > 50);
		return out;
	}

	/** The walk as it was: every relevant name tried against the item's name. */
	private static boolean byWalk(String normalised, Set<String> rel)
	{
		if (rel.contains(normalised))
		{
			return true;
		}
		for (String r : rel)
		{
			if (normalised.startsWith(r + " ") || normalised.startsWith(r + "("))
			{
				return true;
			}
		}
		return false;
	}

	@Test
	public void everyNameGetsTheAnswerTheWalkGave()
	{
		Set<String> rel = relevant();
		List<String> names = new ArrayList<>();
		for (String r : rel)
		{
			names.add(r);
			names.add(r + " (eternal)");
			names.add(r + "(inert)");
			names.add(r + " scroll");
			names.add(r + "s");
			names.add("black " + r);
			if (r.length() > 1)
			{
				names.add(r.substring(0, r.length() - 1));
			}
		}
		for (String n : new String[]{"Monkfish", "Shark", "Coins", "Rune pouch", "Prayer potion(4)", "Ring of wealth scroll", "Slayer ringlet",
			"(odd) name", " leading space", "", "Dragon bones", "Cannonball", "Granite cannonball", "Herb sack", "Seed box (open)"})
		{
			names.add(ItemNames.normalize(n));
			names.add(n.toLowerCase());
		}
		int yes = 0;
		for (String n : names)
		{
			boolean walked = byWalk(n, rel);
			assertEquals("'" + n + "'", walked, ReadinessChecker.matchesRelevant(n, rel));
			yes += walked ? 1 : 0;
		}
		assertTrue("the list has names on both sides", yes > 100 && yes < names.size() - 100);
	}

	@Test
	public void aRelevantNameWithNothingBeforeItsFirstBreakStillMatches()
	{
		// an empty relevant name matched anything that began with a space or a bracket; it still does
		Set<String> rel = new HashSet<>();
		rel.add("");
		assertTrue(ReadinessChecker.matchesRelevant("(odd) name", rel));
		assertTrue(ReadinessChecker.matchesRelevant(" leading space", rel));
		assertFalse(ReadinessChecker.matchesRelevant("shark", rel));
		assertEquals(byWalk("shark", rel), ReadinessChecker.matchesRelevant("shark", rel));
	}

	@Test
	public void chargeVariantsOfATeleportItemAreRememberedAndOtherItemsAreNot()
	{
		Set<String> rel = relevant();
		assertTrue(ReadinessChecker.matchesRelevant("slayer ring", rel));
		assertTrue(ReadinessChecker.matchesRelevant("slayer ring (eternal)", rel));
		assertTrue(ReadinessChecker.matchesRelevant("teleport to house", rel));
		assertTrue(ReadinessChecker.matchesRelevant("max cape", rel));
		assertFalse(ReadinessChecker.matchesRelevant("monkfish", rel));
		assertFalse(ReadinessChecker.matchesRelevant("slayer ringlet", rel));
		assertFalse(ReadinessChecker.matchesRelevant("coins", rel));
	}
}
