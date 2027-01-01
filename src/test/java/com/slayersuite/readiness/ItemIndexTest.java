package com.slayersuite.readiness;

import com.google.gson.Gson;
import com.slayersuite.advisor.TravelData;
import com.slayersuite.data.ItemNames;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The index answers what the walk over every name answered, for the names the plugin asks about and the awkward ones a bank holds. */
public class ItemIndexTest
{
	private static final Pattern DEAD = Pattern.compile("\\((inert|uncharged|empty|broken|0)\\)");

	/** Names as the game writes them; the scan normalises them before they reach a set. */
	private static final String[] HAVE = {
		"Slayer ring (8)", "Slayer ring (eternal)", "Slayer ringlet", "Slayer ring(eternal)", "Slayer's staff (e)",
		"Xeric's talisman (inert)", "Xeric's talisman", "Amulet of glory(6)", "Amulet of glory", "Amulet of eternal glory",
		"Ring of dueling(8)", "Games necklace(3)", "Ring of wealth (i5)", "Ring of wealth (i)", "Ring of wealth scroll",
		"Pharaoh's sceptre (uncharged)", "Dragonfire shield (uncharged)", "Dragonfire shield", "Black mask (10) (i)",
		"Max cape (broken)", "Infernal max cape (broken)", "Fire cape (broken)", "Max cape", "Maximum cape",
		"Ectophial", "Ectophial (empty)", "Teleport crystal (5)", "Teleport crystal (inert) (broken)", "Enchanted lyre(i)", "Enchanted lyre(5)",
		"Karamja gloves 4", "Rada's blessing 3", "Cannon base", "Cannon base (or)", "Cannon barrels (or)", "Cannon stand", "Cannon furnace",
		"Construct. cape(t)", "Construction cape(t)", "Dramen staff", "Lunar staff", "Skull sceptre (i)", "Digsite pendant (5)",
		"Burning amulet(5)", "Kharedst's memoirs", "Book of the dead", "Royal seed pod", "Drakan's medallion", "Mythical cape",
		"Fungicide spray 10", "Teleport to house", "Teleport to boat", "Sailing cape(t)", "Camulet", "Bracelet of slaughter",
		"Ring of shadows (uncharged)", "Ring of the elements", "Ring of the elements (empty)", "Teleport  to   house", "(odd) name",
		"Slayer helmet (i)", "Slayer helmet", "Black slayer helmet (i)", "Dwarf multicannon", "Cannonball", "Granite cannonball",
		"Monkfish", "Shark", "Prayer potion(4)", "Super restore(2)", "Rune pouch", "Coins", "Herb sack", "Seed box (open)",
	};

	/** What the plugin asks for by name, besides every teleport item of travel.json. */
	private static final String[] WANT = {
		"Teleport to house", "Construction cape", "Max cape", "Dramen staff", "Lunar staff", "Cannon base", "Cannon barrels",
		"Cannon furnace", "Cannon stand", "Teleport to boat", "Sailing cape", "Slayer ring", "Slayer", "Xeric's talisman",
		"Amulet of glory", "Ring of wealth", "Ring of", "Ring", "Pharaoh's sceptre", "Dragonfire shield", "Dragonfire shield (uncharged)",
		"Black mask", "Fire cape", "Infernal max cape", "Ectophial", "Ectophial (empty)", "Teleport crystal", "Enchanted lyre",
		"Karamja gloves", "Rada's blessing", "Teleport", "Teleport to", "Seed box", "Slayer helmet", "Ring of the elements",
		"Ring of shadows", "Fungicide spray", "Something nobody has", "(odd)", "", "   ", "Cannon",
	};

	/** The walk the ownership check used to do over one set of names. */
	private static boolean ownsByWalk(Set<String> pool, String want)
	{
		if (pool.contains(want))
		{
			return true;
		}
		for (String have : pool)
		{
			if ((have.startsWith(want + " ") || have.startsWith(want + "(")) && !DEAD.matcher(have).find())
			{
				return true;
			}
		}
		return false;
	}

	/** The advisor's old walk for what is carried or banked, word for word: the first variant the set lists decides. */
	private static boolean heldByFirstMatch(Set<String> pool, String want)
	{
		if (pool.contains(want))
		{
			return true;
		}
		for (String have : pool)
		{
			if (have.startsWith(want + " ") || have.startsWith(want + "("))
			{
				return !have.contains("(inert)") && !have.contains("(uncharged)") && !have.contains("(empty)");
			}
		}
		return false;
	}

	/** The same rule without the accident of order: any variant that is not dead counts. */
	private static boolean heldByAnyMatch(Set<String> pool, String want)
	{
		if (pool.contains(want))
		{
			return true;
		}
		for (String have : pool)
		{
			if ((have.startsWith(want + " ") || have.startsWith(want + "("))
				&& !have.contains("(inert)") && !have.contains("(uncharged)") && !have.contains("(empty)"))
			{
				return true;
			}
		}
		return false;
	}

	private static Set<String> pool(String... names)
	{
		Set<String> out = new HashSet<>();
		for (String n : names)
		{
			out.add(ItemNames.normalize(n));
		}
		return out;
	}

	private static List<String> wants()
	{
		Set<String> out = new LinkedHashSet<>();
		for (String w : WANT)
		{
			out.add(ItemNames.normalize(w));
		}
		TravelData travel = new TravelData(new Gson());
		travel.load();
		assertTrue("travel.json names its teleport items", travel.itemNames().size() > 20);
		for (String w : travel.itemNames())
		{
			out.add(ItemNames.normalize(w));
		}
		// every name a bank can hold is also a name someone may ask for
		for (String h : HAVE)
		{
			out.add(ItemNames.normalize(h));
		}
		return new ArrayList<>(out);
	}

	@Test
	public void aSetOfOneNameAnswersAsBothOldWalksDid()
	{
		List<String> wants = wants();
		for (String have : HAVE)
		{
			Set<String> one = pool(have);
			ItemIndex index = new ItemIndex(one);
			for (String want : wants)
			{
				assertEquals("owns '" + want + "' with " + one, ownsByWalk(one, want), index.owns(want));
				assertEquals("holds '" + want + "' with " + one, heldByFirstMatch(one, want), index.holds(want));
			}
		}
	}

	@Test
	public void aWholeBankAnswersAsTheWalkDid()
	{
		List<String> wants = wants();
		List<String> all = new ArrayList<>(Arrays.asList(HAVE));
		Random random = new Random(20240817L);
		for (int round = 0; round < 200; round++)
		{
			Collections.shuffle(all, random);
			int size = round == 0 ? all.size() : 1 + random.nextInt(all.size());
			Set<String> some = pool(all.subList(0, size).toArray(new String[0]));
			ItemIndex index = new ItemIndex(some);
			for (String want : wants)
			{
				assertEquals("owns '" + want + "' with " + some, ownsByWalk(some, want), index.owns(want));
				assertEquals("holds '" + want + "' with " + some, heldByAnyMatch(some, want), index.holds(want));
			}
		}
	}

	@Test
	public void chargeVariantsCountAndDeadOnesDoNot()
	{
		ItemIndex index = new ItemIndex(pool("Slayer ring (eternal)", "Xeric's talisman (inert)", "Pharaoh's sceptre (uncharged)", "Ectophial (empty)", "Amulet of glory(6)"));
		assertTrue(index.owns("slayer ring"));
		assertTrue(index.owns("amulet of glory"));
		assertFalse(index.owns("xeric's talisman"));
		assertFalse(index.owns("pharaoh's sceptre"));
		assertFalse(index.owns("ectophial"));
		assertFalse(index.holds("xeric's talisman"));
		assertFalse(index.holds("pharaoh's sceptre"));
		assertFalse(index.holds("ectophial"));
	}

	@Test
	public void aNameAskedForInFullIsOwnedWhateverItsEnding()
	{
		ItemIndex index = new ItemIndex(pool("Dragonfire shield (uncharged)"));
		assertTrue(index.owns("dragonfire shield (uncharged)"));
		assertFalse(index.owns("dragonfire shield"));
	}

	@Test
	public void aBrokenVariantIsCarriedButNotOwned()
	{
		ItemIndex index = new ItemIndex(pool("Fire cape (broken)"));
		assertFalse(index.owns("fire cape"));
		assertTrue(index.holds("fire cape"));
	}

	@Test
	public void onlyAWholeWordStartCounts()
	{
		ItemIndex index = new ItemIndex(pool("Slayer ringlet", "Ring of wealth scroll"));
		assertFalse(index.owns("slayer ring"));
		assertFalse(index.owns("slayer rin"));
		// the rule as it stands: a longer name that starts with the item's name and a space counts as the item
		assertTrue(index.owns("ring of wealth"));
		assertFalse(index.owns("ring of wealth scroll (i)"));
	}

	@Test
	public void aLiveVariantIsFoundBesideADeadOne()
	{
		// the old walk for carried items stopped at whichever of the two the set listed first
		ItemIndex index = new ItemIndex(pool("Ring of the elements (empty)", "Ring of the elements (charged)"));
		assertTrue(index.holds("ring of the elements"));
		assertTrue(index.owns("ring of the elements"));
	}

	@Test
	public void nothingIsOwnedFromAnEmptySet()
	{
		ItemIndex index = new ItemIndex(new HashSet<>());
		assertFalse(index.owns("slayer ring"));
		assertFalse(index.holds("slayer ring"));
		assertFalse(index.holds(""));
	}
}
