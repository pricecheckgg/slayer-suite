package com.slayersuite;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.slayersuite.data.DropRecord;
import com.slayersuite.data.ItemGroups;
import com.slayersuite.data.ItemNames;
import com.slayersuite.data.ItemRule;
import com.slayersuite.data.LocationRecord;
import com.slayersuite.data.MonsterRecord;
import com.slayersuite.data.SlayerDataset;
import com.slayersuite.data.TaskRecord;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class DatasetTest
{
	private SlayerDataset load()
	{
		SlayerDataset d = new SlayerDataset(new Gson());
		d.load();
		return d;
	}

	@Test
	public void loadsAndIndexes()
	{
		SlayerDataset d = load();
		assertTrue(d.isLoaded());
		assertTrue("expected at least 60 tasks, got " + d.getTasks().size(), d.getTasks().size() >= 60);
		assertTrue(d.getItems().keys().contains("slayer_helm"));
	}

	/** Tasks the wiki gives no place for: umbrella pages and two bosses whose pages have no pins yet. Anything else here is a build regression. */
	private static final java.util.Set<String> KNOWN_WITHOUT_LOCATIONS = new java.util.HashSet<>(java.util.Arrays.asList(
		"dragons", "giants", "the-maggot-king", "the-shellbane-gryphon", "tzkal-zuk"));

	@Test
	public void everyTaskHasSomewhereToGo()
	{
		SlayerDataset d = load();
		java.util.List<String> missing = new java.util.ArrayList<>();
		int withRegions = 0;
		for (com.slayersuite.data.TaskRecord t : d.getTasks())
		{
			if (t.getLocations().isEmpty())
			{
				if (!KNOWN_WITHOUT_LOCATIONS.contains(t.getKey()))
				{
					missing.add(t.getKey());
				}
				continue;
			}
			boolean regions = false;
			for (com.slayersuite.data.LocationRecord l : t.getLocations())
			{
				if (l.getRegions() != null && !l.getRegions().isEmpty())
				{
					regions = true;
					break;
				}
			}
			if (regions)
			{
				withRegions++;
			}
		}
		assertTrue("tasks with no locations at all: " + missing, missing.isEmpty());
		assertTrue("only " + withRegions + " tasks have a location with map regions", withRegions >= 125);
		assertFalse(d.find("cockatrice").getLocations().isEmpty());
	}

	@Test
	public void findsTasksTheWayTheCorePluginSpellsThem()
	{
		SlayerDataset d = load();
		assertEquals("aberrant-spectres", d.find("aberrant spectres").getKey());
		assertEquals("aberrant-spectres", d.find("Aberrant Spectre").getKey());
		assertEquals("kalphites", d.find("kalphite").getKey());
		assertEquals("cave-krakens", d.find("cave kraken").getKey());
		assertEquals("dark-beast", d.find("dark beasts").getKey());
		assertEquals("tzhaar", d.find("TzHaar").getKey());
		assertEquals("fossil-island-wyverns", d.find("fossil island wyverns").getKey());
		assertEquals("gargoyles", d.find("Gargoyles").getKey());
		assertNull(d.find("not a real task"));
		assertNull(d.find(""));
	}

	@Test
	public void requiredItemsAndRegionsArePresent()
	{
		SlayerDataset d = load();
		TaskRecord t = d.find("aberrant spectres");
		assertNotNull(t);
		boolean nosePeg = false;
		for (ItemRule r : t.getRequiredItems())
		{
			nosePeg |= r.getAnyOf().contains("nose_peg") && r.getAnyOf().contains("slayer_helm") && r.isRequired();
		}
		assertTrue(nosePeg);
		assertTrue(t.getSuperiors().contains("Abhorrent spectre"));
		assertEquals(Integer.valueOf(60), t.getSlayerLevel());
		LocationRecord loc = d.locationFor(t, new int[]{13623});
		assertNotNull(loc);
		assertEquals("Slayer Tower", loc.getName());
		assertEquals(Boolean.FALSE, loc.getCannon());
		assertNull(d.locationFor(t, new int[]{12850}));

		TaskRecord g = d.find("gargoyles");
		assertNotNull(g.getFinishingItem());
		assertEquals(Integer.valueOf(9), g.getFinishingItem().getThreshold());
		assertTrue(g.getFinishingItem().getAnyOf().contains("rock_hammer"));
	}

	/**
	 * Wiki markup that must never reach a string of the dataset: an HTML entity, a tag, link or template brackets,
	 * the quote marks of bold and italics, a pipe, a line break, a character the client's fonts cannot draw
	 * (en dash, curly quotes, thin space), a stray space, empty brackets. tools/build-dataset.py holds its
	 * output to the same list when it builds.
	 */
	private static final Pattern MARKUP = Pattern.compile(
		"&#?[A-Za-z0-9]+;"
			+ "|</?[A-Za-z!][^<>]*>"
			+ "|\\[\\[|\\]\\]|\\{\\{|\\}\\}"
			+ "|''"
			+ "|\\|"
			+ "|[\\x00-\\x1f\\x7f]"
			+ "|[\\u2010-\\u2013\\u2018\\u2019\\u201c\\u201d\\u2212\\ufffc]"
			+ "|[\\u00a0\\u2002\\u2003\\u2007\\u2009\\u200a-\\u200d\\u202f\\u2060\\ufeff]"
			+ "|^\\s|\\s$|  |\\(\\s*\\)");

	private static Reader resource(String name)
	{
		return new InputStreamReader(SlayerDataset.class.getResourceAsStream("/com/slayersuite/data/" + name), StandardCharsets.UTF_8);
	}

	/** Every string below a JSON node, with where it stands. */
	private static void strings(JsonElement node, String where, List<String[]> out)
	{
		if (node.isJsonObject())
		{
			for (Map.Entry<String, JsonElement> e : node.getAsJsonObject().entrySet())
			{
				strings(e.getValue(), where + "." + e.getKey(), out);
			}
		}
		else if (node.isJsonArray())
		{
			for (JsonElement e : node.getAsJsonArray())
			{
				strings(e, where, out);
			}
		}
		else if (node.isJsonPrimitive() && node.getAsJsonPrimitive().isString())
		{
			out.add(new String[]{where, node.getAsString()});
		}
	}

	@Test
	public void theMarkupCheckSeesTheLeaksItIsFor()
	{
		for (String leak : new String[]{
			"Fossil Island &ndash; South end of the Tar Swamp", "148&thinsp;The damage roll", "12&#160;Basilisks",
			"10<ref name=\"a\" />", "5 Adults</br>3 Babies", "a <!-- b --> c", "[[Slayer Tower]]", "Tower]]", "{{FloorNumber|uk=1}}", "uk=1}}",
			"''guide''", "10|13", "|Shade Catacombs", "Black bear\n", "26 (melee)\n30 (ranged)", "1\u201312", "Vardorvis\u2019 axes",
			"8\u00a0Babies", " 12 Basilisks", "7 Babies  5 Brutals", "Slayer Tower ()", "Lovakengj ( )"})
		{
			assertTrue("not seen as markup: " + leak, MARKUP.matcher(leak).find());
		}
		for (String fine : new String[]{
			"Fossil Island - South end of the Tar Swamp", "148", "11 total [6+5]", "Kourend & Kebos", "K'ril Tsutsaroth",
			"Forthos Dungeon \u2014 Burial tomb", "9 (Stab), 12\u00d72 (Ranged)", "Slayer Tower (basement)", "1/512 x3", "below <4 Hitpoints", ""})
		{
			assertFalse("taken for markup: " + fine, MARKUP.matcher(fine).find());
		}
	}

	@Test
	public void noStringOfTheDatasetCarriesWikiMarkup() throws IOException
	{
		List<String[]> all = new ArrayList<>();
		try (Reader r = resource("monsters.json"))
		{
			strings(new Gson().fromJson(r, JsonElement.class), "", all);
		}
		assertTrue("only " + all.size() + " strings read, the walk missed the dataset", all.size() > 20000);
		List<String> leaks = new ArrayList<>();
		for (String[] s : all)
		{
			if (MARKUP.matcher(s[1]).find())
			{
				leaks.add(s[0] + " = \"" + s[1] + "\"");
			}
		}
		assertTrue(leaks.size() + " strings with wiki markup: " + leaks.subList(0, Math.min(10, leaks.size())), leaks.isEmpty());
	}

	@Test
	public void noBankMasterOrFairyRingNameCarriesWikiMarkup() throws IOException
	{
		for (String file : new String[]{"banks.tsv", "masters.tsv", "fairy-codes.tsv"})
		{
			int cells = 0;
			try (BufferedReader r = new BufferedReader(resource(file)))
			{
				for (String line = r.readLine(); line != null; line = r.readLine())
				{
					if (line.startsWith("#"))
					{
						continue;
					}
					for (String cell : line.split("\t", -1))
					{
						cells++;
						assertFalse(file + ": wiki markup in \"" + cell + "\"", MARKUP.matcher(cell).find());
					}
				}
			}
			assertTrue(file + " is empty", cells > 0);
		}
	}

	@Test
	public void theTwoLeaksThatWereReportedAreGone()
	{
		SlayerDataset d = load();
		TaskRecord archaeologist = d.byKey("deranged-archaeologist");
		assertNotNull(archaeologist);
		// the wiki writes the dash as &ndash;; the client's fonts have no en dash, so it is a hyphen here
		assertEquals("Fossil Island - South end of the Tar Swamp", archaeologist.getLocations().get(0).getName());
		for (String key : new String[]{"tzkal-zuk", "tzhaar"})
		{
			MonsterRecord zuk = d.byKey(key).monsterNamed("TzKal-Zuk");
			assertNotNull(key, zuk);
			assertTrue("the footnote rode along with the max hit: " + zuk.getMaxHit(), zuk.getMaxHit().matches("\\d+"));
		}
	}

	/** The monster is one of the task's, by the name the game shows, and the attack guard's lookup leads to the task. */
	private void assertCountsFor(String taskKey, String npcName)
	{
		SlayerDataset d = load();
		TaskRecord task = d.byKey(taskKey);
		assertNotNull(taskKey, task);
		MonsterRecord m = task.monsterNamed(npcName);
		assertNotNull(npcName + " is not among the monsters of " + taskKey, m);
		assertSame(npcName + " leads to another task", task, d.forMonsterName(npcName));
		assertNotNull(npcName + " has no Hitpoints", m.getHitpoints());
		assertFalse(npcName + " took the place of the task's main monster", m == task.primaryMonster());
	}

	// Four monsters that count for a task on the wiki but are not in the table of the task's page.

	@Test
	public void ancientBansheeCountsForBanshees()
	{
		assertCountsFor("banshees", "Ancient Banshee");
	}

	@Test
	public void skeletalHandCountsForCrawlingHands()
	{
		assertCountsFor("crawling-hands", "Skeletal Hand");
	}

	@Test
	public void skeletonCaptainCountsForSkeletons()
	{
		assertCountsFor("skeletons", "Skeleton captain");
	}

	@Test
	public void skeletonFremennikCountsForSkeletons()
	{
		assertCountsFor("skeletons", "Skeleton Fremennik");
	}

	@Test
	public void aTableRowOfSeveralMonstersGivesEachOfThem()
	{
		// the three Dagannoth Kings share one row of the task page
		assertCountsFor("dagannoth", "Dagannoth Rex");
		assertCountsFor("dagannoth", "Dagannoth Supreme");
		assertEquals("Dagannoth Prime", load().byKey("dagannoth").monsterNamed("Dagannoth Prime").getLabel());
	}

	@Test
	public void extrasAreKnownByNameAndLeftOutOfTheTasksOddsAndChecks()
	{
		DropRecord whip = new DropRecord();
		whip.setName("Abyssal whip");
		whip.setP(1.0 / 512);
		MonsterRecord listed = new MonsterRecord();
		listed.setName("Abyssal demon");
		listed.setLabel("Abyssal demon");
		listed.setDrops(Arrays.asList(whip));
		DropRecord ashes = new DropRecord();
		ashes.setName("Abyssal ashes");
		ashes.setP(1.0 / 20);
		MonsterRecord extra = new MonsterRecord();
		extra.setName("Reanimated abyssal");
		extra.setLabel("Reanimated abyssal");
		extra.setExtra(true);
		extra.setPoisonous(true);
		extra.setVenomous(true);
		extra.setDrops(Arrays.asList(ashes));
		TaskRecord t = new TaskRecord();
		t.setMonsters(Arrays.asList(listed, extra));
		assertSame(extra, t.monsterNamed("Reanimated abyssal"));
		assertSame(listed, t.primaryMonster());
		assertFalse(t.anyPoisonous());
		assertFalse(t.anyVenomous());
		assertEquals(1, t.rareDrops().size());
		assertEquals("Abyssal whip", t.rareDrops().get(0).getName());

		// in the built file an extra never comes before a listed monster, so the main monster is always a listed one
		for (TaskRecord task : load().getTasks())
		{
			boolean extras = false;
			for (MonsterRecord m : task.getMonsters())
			{
				assertFalse(task.getKey() + ": " + m.getName() + " is listed after an extra", extras && !m.isExtra());
				extras |= m.isExtra();
			}
			MonsterRecord main = task.primaryMonster();
			assertFalse(task.getKey() + ": the main monster is an extra", main != null && main.isExtra());
		}
	}

	/** Mortimer's tasks as his wiki page lists them. He assigns nothing without a superior, and the card's odds need its name. */
	private static final String[] MORTIMER = {
		"crawling-hands", "cave-crawlers", "banshees", "rockslugs", "cockatrice", "pyrefiends", "basilisks", "infernal-mages",
		"bloodveld", "gryphons", "jellies", "custodian-stalker", "turoth", "warped-creatures", "cave-horrors", "aberrant-spectres",
		"wyrms", "dust-devils", "kurask", "venators", "gargoyles", "aquanites", "nechryael", "drakes", "abyssal-demons", "dark-beast",
		"araxytes", "smoke-devils", "hydras"};

	@Test
	public void mortimersTasksAreAllThere()
	{
		SlayerDataset d = load();
		assertEquals(29, MORTIMER.length);
		for (String key : MORTIMER)
		{
			TaskRecord t = d.byKey(key);
			assertNotNull("Mortimer's task is missing: " + key, t);
			assertFalse(key + " has no monster", t.getMonsters().isEmpty());
			assertFalse(key + " names no superior", t.getSuperiors().isEmpty());
			boolean regions = false;
			for (LocationRecord l : t.getLocations())
			{
				regions |= l.getRegions() != null && !l.getRegions().isEmpty();
			}
			assertTrue(key + " has no place with map regions", regions);
		}
	}

	@Test
	public void pinsWrittenEitherWayOnTheWikiAreRead()
	{
		SlayerDataset d = load();
		// the task pages of both write their pins as x:N,y:N; read as N,N only, they had no place on the map at all
		for (String key : new String[]{"venators", "gryphons"})
		{
			for (LocationRecord l : d.byKey(key).getLocations())
			{
				assertTrue(key + ": no pins at " + l.getName(), l.hasCoordinates() && !l.getPins().isEmpty() && !l.getRegions().isEmpty());
			}
		}
		// the task-only gryphon cave, east of the open one
		LocationRecord east = d.locationFor(d.byKey("gryphons"), new int[]{12938});
		assertNotNull(east);
		assertEquals(18, east.getSpawnCount());
		// a row of the table takes its own pins, not those of a place with a longer name
		LocationRecord wilderness = null;
		for (LocationRecord l : d.byKey("aviansie").getLocations())
		{
			if ("Wilderness God Wars Dungeon".equals(l.getName()))
			{
				wilderness = l;
			}
		}
		assertNotNull(wilderness);
		assertFalse("the Wilderness dungeon has the pins of the God Wars Dungeon proper", wilderness.coversRegion(11346));
	}

	@Test
	public void everyItemRuleNamesAGroupThatExists()
	{
		SlayerDataset d = load();
		Set<String> known = d.getItems().keys();
		for (TaskRecord t : d.getTasks())
		{
			for (ItemRule r : t.allRules())
			{
				assertFalse(t.getKey() + " has a rule without a group", r.getAnyOf().isEmpty());
				for (String group : r.getAnyOf())
				{
					assertTrue(t.getKey() + " names the group " + group + ", which items.json does not have", known.contains(group));
				}
			}
		}
	}

	@Test
	public void aGoadingPotionIsRecommendedAndNeverRequired()
	{
		SlayerDataset d = load();
		Set<String> held = new HashSet<>(Arrays.asList(ItemNames.normalize("Goading potion(3)")));
		assertTrue("a potion with doses left is the potion", d.getItems().satisfied("goading_potion", held));
		assertEquals("Goading potion", d.getItems().label("goading_potion"));
		// the three are not aggressive, and the wiki's task pages name the potion for them
		for (String key : new String[]{"dust-devils", "nechryael", "abyssal-demons"})
		{
			boolean recommended = false;
			for (ItemRule r : d.byKey(key).allRules())
			{
				recommended |= r.getAnyOf().contains("goading_potion") && !r.isRequired();
			}
			assertTrue(key + " does not recommend a goading potion", recommended);
		}
		for (TaskRecord t : d.getTasks())
		{
			for (ItemRule r : t.allRules())
			{
				assertFalse(t.getKey() + " requires a goading potion", r.isRequired() && r.getAnyOf().contains("goading_potion"));
			}
		}
	}

	@Test
	public void itemNameNormalisation()
	{
		assertEquals("black mask", ItemNames.normalize("Black mask (10) (i)"));
		assertEquals("slayer helmet", ItemNames.normalize("Slayer helmet (i)"));
		assertEquals("antifire potion", ItemNames.normalize("Antifire potion(4)"));
		assertEquals("extended super antifire", ItemNames.normalize("Extended super antifire(2)"));
		assertEquals("anti-venom+", ItemNames.normalize("Anti-venom+(4)"));
		assertEquals("fungicide spray", ItemNames.normalize("Fungicide spray 10"));
		assertEquals("dragonfire shield (uncharged)", ItemNames.normalize("Dragonfire shield (uncharged)"));
		assertEquals("bullseye lantern (lit)", ItemNames.normalize("Bullseye lantern (lit)"));
		assertEquals("salve amulet", ItemNames.normalize("Salve amulet(ei)"));
		assertEquals("kandarin headgear", ItemNames.normalize("Kandarin headgear 4"));
	}

	@Test
	public void itemGroupsMatchHeldNames()
	{
		SlayerDataset d = load();
		ItemGroups items = d.getItems();
		Set<String> held = new HashSet<>(Arrays.asList(
			ItemNames.normalize("Black mask (10)"),
			ItemNames.normalize("Super antifire potion(3)"),
			ItemNames.normalize("Cannon base"),
			ItemNames.normalize("Cannon stand")));
		assertTrue(items.satisfied("black_mask", held));
		assertFalse(items.satisfied("slayer_helm", held));
		assertTrue(items.anySatisfied(Arrays.asList("slayer_helm", "black_mask"), held));
		assertTrue(items.satisfied("antifire_potion", held));
		assertFalse("needs all four parts", items.satisfied("cannon_parts", held));
		assertEquals("Black mask", items.heldName(Arrays.asList("slayer_helm", "black_mask"), held));
	}

	@Test
	public void aMonsterFiledUnderTwoTasksCountsForBoth()
	{
		SlayerDataset d = load();
		java.util.Map<String, java.util.List<TaskRecord>> seen = new java.util.HashMap<>();
		for (TaskRecord t : d.getTasks())
		{
			for (MonsterRecord m : t.getMonsters())
			{
				if (m.getName() != null)
				{
					seen.computeIfAbsent(m.getName(), k -> new java.util.ArrayList<>()).add(t);
				}
			}
		}
		int shared = 0;
		for (java.util.Map.Entry<String, java.util.List<TaskRecord>> e : seen.entrySet())
		{
			for (TaskRecord t : e.getValue())
			{
				assertTrue(e.getKey() + " should count for " + t.getName(), d.countsFor(e.getKey(), t));
			}
			if (new java.util.HashSet<>(e.getValue()).size() > 1)
			{
				shared++;
			}
		}
		assertTrue("the dataset has monsters filed under two tasks; this test needs one", shared > 0);
		assertFalse(d.countsFor("Man", d.find("Abyssal demons")));
		assertFalse(d.countsFor("", d.find("Abyssal demons")));
		assertFalse(d.countsFor("Abyssal demon", null));
	}

	@Test
	public void everyTaskHasAnIcon()
	{
		// the panel's lists and the card draw it; a task without one leaves a hole in the list
		for (TaskRecord t : load().getTasks())
		{
			assertTrue(t.getName() + " has no icon", t.getIconItemId() != null && t.getIconItemId() > 0);
		}
	}
}
