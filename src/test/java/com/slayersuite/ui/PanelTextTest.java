package com.slayersuite.ui;

import com.google.gson.Gson;
import com.slayersuite.advisor.AccountView;
import com.slayersuite.advisor.LocationScorer;
import com.slayersuite.advisor.ScoredLocation;
import com.slayersuite.advisor.TravelData;
import com.slayersuite.data.LocationRecord;
import com.slayersuite.history.TaskStats;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The panel's words. Where the short form is made from a sentence another part writes, the test
 * takes that sentence from the part itself when it can, so a change of wording there fails here.
 */
public class PanelTextTest
{
	private static final long MIN = 60_000L;
	private static final long HOUR = 60 * MIN;

	/** An account with level 60 in everything, no quests and no teleports. */
	private static final AccountView ACCOUNT = new AccountView()
	{
		@Override
		public boolean questFinished(String q)
		{
			return false;
		}

		@Override
		public boolean questStarted(String q)
		{
			return false;
		}

		@Override
		public boolean diaryComplete(String d)
		{
			return false;
		}

		@Override
		public int spellbook()
		{
			return 0;
		}

		@Override
		public boolean ownsItem(String n)
		{
			return false;
		}

		@Override
		public boolean fairyRingsUsable()
		{
			return false;
		}

		@Override
		public boolean ownsCannon()
		{
			return false;
		}

		@Override
		public int skillLevel(String skill)
		{
			return 60;
		}

		@Override
		public boolean hasHouseFacility(String f)
		{
			return false;
		}

		@Override
		public boolean jewelleryBoxCovers(String item)
		{
			return false;
		}

		@Override
		public boolean houseScanned()
		{
			return false;
		}

		@Override
		public boolean canTeleportHome()
		{
			return false;
		}
	};

	private static ScoredLocation scored(String spot, LocationScorer.Options options)
	{
		TravelData travel = new TravelData(new Gson());
		travel.load();
		LocationRecord loc = new LocationRecord();
		loc.setName(spot);
		return new LocationScorer(travel).score(loc, ACCOUNT, options);
	}

	// ---------------------------------------------------------------- units

	@Test
	public void coinsKeepOneSpellingAndNeverGrowWide()
	{
		assertEquals("950", PanelText.gp(950));
		assertEquals("9.6k", PanelText.gp(9_600));
		assertEquals("133k", PanelText.gp(133_400));
		assertEquals("61.3m", PanelText.gp(61_340_000));
		assertEquals("123m", PanelText.gp(123_400_000));
		assertEquals("1.2b", PanelText.gp(1_230_000_000L));
	}

	@Test
	public void killsAreExactUntilTenThousand()
	{
		assertEquals("0", PanelText.count(0));
		assertEquals("1,291", PanelText.count(1_291));
		assertEquals("9,999", PanelText.count(9_999));
		assertEquals("48k", PanelText.count(48_210));
		assertEquals("1.2m", PanelText.count(1_230_000));
		assertEquals("1 kill", PanelText.kills(1));
		assertEquals("1,083 kills", PanelText.kills(1_083));
	}

	@Test
	public void timeIsMinutesThenHoursAndMinutesThenWholeHours()
	{
		assertEquals("--", PanelText.time(0));
		assertEquals("--", PanelText.time(MIN));
		assertEquals("47m", PanelText.time(47 * MIN));
		assertEquals("8h 38m", PanelText.time(8 * HOUR + 38 * MIN));
		assertEquals("99h 59m", PanelText.time(99 * HOUR + 59 * MIN));
		assertEquals("171h", PanelText.time(171 * HOUR + 20 * MIN));
	}

	@Test
	public void ratesArePerHourWithASlash()
	{
		assertEquals("520/h", PanelText.rate(519.6));
		assertEquals("--", PanelText.rate(0));
		assertEquals("520/h, 39k xp/h, 133k gp/h", PanelText.rates(520, 39_000, 133_300));
		assertEquals("1,291 kills, 4h 33m, 1.6m gp", PanelText.totals(1_291, 4 * HOUR + 33 * MIN, 1_640_000));
		assertEquals("12 kills, 31k gp", PanelText.totals(12, 30_000, 31_000));
		assertEquals("1 task", PanelText.plural(1, "task"));
		assertEquals("3 tasks", PanelText.plural(3, "task"));
	}

	// ---------------------------------------------------------------- the task

	@Test
	public void theBadgeTooltipSaysWhySlayingModeIsOnOrOff()
	{
		assertEquals("Slaying: slayer helmet carried", PanelText.modeWhy("Slaying mode: on (slayer helmet with you)", true));
		assertEquals("Slaying: in a task area", PanelText.modeWhy("Slaying mode: on (in a task area)", true));
		assertEquals("Slaying: always on", PanelText.modeWhy("Slaying mode: always on", true));
		assertEquals("Dormant: no helmet carried, not in a task area", PanelText.modeWhy("Slaying mode: off (no helmet with you, not in a task area)", false));
		assertEquals("Dormant: overlays and alerts are muted", PanelText.modeWhy("Slaying mode: off (overlays and alerts are muted)", false));
		assertEquals("Dormant", PanelText.modeWhy(null, false));
	}

	@Test
	public void aSlayerLevelTheAccountHasIsNotShown()
	{
		assertNull(PanelText.needs(52, 87, null));
		assertNull(PanelText.needs(52, 52, null));
		assertNull("a level of 1 is no requirement", PanelText.needs(1, 1, null));
		assertNull(PanelText.needs(null, 87, " "));
	}

	@Test
	public void aSlayerLevelShowsOnlyWhenTheAccountIsKnownToBeBelowIt()
	{
		assertEquals("52 Slayer", PanelText.needs(52, 40, null));
		assertNull("not logged in: a task in hand means the master saw the level", PanelText.needs(52, -1, null));
	}

	@Test
	public void otherRequirementsAlwaysShowBecauseTheyCannotBeChecked()
	{
		assertEquals("Desert Treasure I (partial)", PanelText.needs(65, 87, "Desert Treasure I (partial)"));
		assertEquals("65 Slayer, Desert Treasure I (partial)", PanelText.needs(65, 40, "Desert Treasure I (partial)"));
		assertEquals("Priest in Peril", PanelText.needs(85, -1, "Priest in Peril"));
	}

	@Test
	public void theAdviceSentencesBecomeALabelAndAValue()
	{
		PanelText.Line better = PanelText.tip("One of your better tasks: a bracelet of slaughter would stretch it.");
		assertEquals("Wear", better.getKey());
		assertEquals("Bracelet of slaughter", better.getText());
		assertTrue(better.getWhy().contains("above your median"));
		PanelText.Line weaker = PanelText.tip("One of your weaker tasks: a bracelet of expeditious would get it over with.");
		assertEquals("Wear", weaker.getKey());
		assertEquals("Expeditious bracelet", weaker.getText());
		assertTrue(weaker.getWhy().contains("below your median"));
		PanelText.Line longer = PanelText.tip("Longer tasks of this are a Slayer reward unlock you have not bought.");
		assertEquals("Unlock", longer.getKey());
		assertEquals("Longer tasks", longer.getText());
	}

	@Test
	public void adviceThisClassDoesNotKnowIsLeftToShowInFull()
	{
		assertNull(PanelText.tip("Something the history may say one day."));
		assertNull(PanelText.tip(null));
	}

	@Test
	public void noAdviceKeepsTheFillerTheOwnerNamed()
	{
		for (String sentence : new String[]{"One of your better tasks: a bracelet of slaughter would stretch it.",
			"One of your weaker tasks: a bracelet of expeditious would get it over with.", "Longer tasks of this are a Slayer reward unlock you have not bought."})
		{
			PanelText.Line line = PanelText.tip(sentence);
			for (String shown : new String[]{line.getKey(), line.getText(), line.getWhy()})
			{
				assertFalse(shown, shown.toLowerCase().contains("one of your"));
				assertFalse(shown, shown.contains("would"));
			}
		}
	}

	@Test
	public void whatIsNotCarriedIsSaidInTwoOrThreeWords()
	{
		assertEquals("No food", PanelText.problem("Food", "Cannonballs"));
		assertEquals("No prayer restores", PanelText.problem("Prayer potions or super restores", "Cannonballs"));
		assertEquals("No cannonballs", PanelText.problem("Cannonballs", "Cannonballs"));
		assertEquals("Dwarf Cannon not finished", PanelText.problem("Dwarf Cannon quest", "Cannonballs"));
		assertEquals("No Slayer helmet or Facemask", PanelText.lacking("Slayer helmet or Facemask"));
	}

	@Test
	public void warningsThatAreAlreadyStatementsStay()
	{
		assertEquals("Cannon cannot be placed here", PanelText.problem("Cannon cannot be placed here", "Cannonballs"));
		assertEquals("Cannon is useless here", PanelText.problem("Cannon is useless here", "Cannonballs"));
		assertEquals("Leave the cannon", PanelText.problem("Leave the cannon", "Cannonballs"));
		assertEquals("", PanelText.problem(null, "Cannonballs"));
	}

	@Test
	public void theReasonForAnItemGoesInItsTooltip()
	{
		assertEquals("Required: stops the stat drain. In your bank.", PanelText.lackingWhy(true, "stops the stat drain", true));
		assertEquals("Recommended: it brings them to you.", PanelText.lackingWhy(false, "it brings them to you", false));
		assertEquals("Required.", PanelText.lackingWhy(true, null, false));
	}

	@Test
	public void theSuppliesHeadlineNamesTheSupplyAndTheKills()
	{
		assertEquals("Prayer short by 26 kills", PanelText.shortBy("prayer", 26));
		assertEquals("Potions short by 1 kill", PanelText.shortBy("potions", 1));
	}

	// ---------------------------------------------------------------- spots

	@Test
	public void aSpotSaysWhatItHasAndNotWhatItLacks()
	{
		assertEquals(Arrays.asList("multi", "safespot", "18 spawns"), PanelText.spotHas(false, false, true, true, 18));
		assertEquals(Arrays.asList("safespot", "10 spawns"), PanelText.spotHas(false, false, false, true, 10));
		assertEquals(Arrays.asList("cannon", "1 spawn"), PanelText.spotHas(true, false, null, null, 1));
		assertEquals(Collections.emptyList(), PanelText.spotHas(null, false, null, null, 0));
		assertEquals(Collections.emptyList(), PanelText.spotHas(false, true, false, false, 0));
	}

	@Test
	public void aCannonTheMonstersAreImmuneToIsSaidAsSuch()
	{
		assertEquals(Arrays.asList("cannon (immune)", "multi"), PanelText.spotHas(true, true, true, false, 0));
	}

	@Test
	public void travelIsTheWayAndTheTime()
	{
		assertEquals("Xeric's talisman, 27s", PanelText.travel("Xeric's talisman", "27s"));
		assertEquals("Xeric's talisman", PanelText.travel("Xeric's talisman", null));
		assertEquals("10m on foot", PanelText.travel(null, "10m"));
		assertEquals("On foot", PanelText.travel(null, null));
	}

	@Test
	public void yourOwnRatesAreShortenedFromTheScorersOwnWords()
	{
		Map<String, double[]> own = new HashMap<>();
		own.put("Catacombs of Kourend", new double[]{519.6, 133_400, 39_000});
		LocationScorer.Options options = new LocationScorer.Options();
		options.ownRates = own;
		String scored = scored("Catacombs of Kourend", options).getOwnRate();
		assertEquals("520 kills/h, 133k gp/h for you here", scored);
		assertEquals("520/h, 133k gp/h, yours", PanelText.ownRate(scored));
	}

	@Test
	public void ownRatesWordedAnotherWayLoseOnlyTheFiller()
	{
		assertEquals("about 520 an hour", PanelText.ownRate("about 520 an hour for you here"));
		assertNull(PanelText.ownRate(null));
	}

	@Test
	public void aLockedSpotNamesEveryRequirementFromTheScorersOwnReasons()
	{
		ScoredLocation cavern = scored("Ynysdail Cavern", new LocationScorer.Options());
		assertTrue(cavern.isLocked());
		assertTrue(cavern.getReasons().toString(), cavern.getReasons().contains("needs 73 Sailing (you have 60)"));
		assertEquals("Needs 73 Sailing (have 60)", PanelText.needs(cavern.getReasons()));
		assertEquals("Needs 62 Agility (have 58), Lost city", PanelText.needs(Arrays.asList("cannon", "needs 62 Agility (you have 58)", "needs Lost city", "14m from here")));
	}

	@Test
	public void aSpotThatIsNotLockedHasNoNeedsLine()
	{
		assertNull(PanelText.needs(Arrays.asList("multi", "safespot", "27s from here")));
		assertNull(PanelText.needs((java.util.List<String>) null));
	}

	// ---------------------------------------------------------------- the way there

	@Test
	public void distanceIsTilesAndADirectionInWords()
	{
		assertEquals("1.2k tiles north-west", PanelText.distance(1_243, "NW"));
		assertEquals("1 tile south", PanelText.distance(1, "S"));
		assertEquals("40 tiles", PanelText.distance(40, ""));
		assertEquals("40 tiles", PanelText.distance(40, null));
	}

	@Test
	public void theNextStepLosesTheLegTheCardAlreadyShows()
	{
		String leg = "Bank first: Ferox Enclave bank, then Duradel";
		assertEquals("Use Ring of dueling (in your bank), then walk 12 tiles (about 21s)",
			PanelText.step(leg + ". Use Ring of dueling (it is in your bank), then walk 12 tiles (about 21s)", leg));
		assertEquals("", PanelText.step(leg, leg));
		assertEquals("", PanelText.step(null, leg));
		assertEquals("Walk 40 tiles north; follow the arrow", PanelText.step("Walk 40 tiles north; follow the arrow", null));
	}

	@Test
	public void theNextStepLosesItsFiller()
	{
		assertEquals("Head north, 1.2k tiles", PanelText.step("Head north, 1.2k tiles; no teleport you own", null));
		assertEquals("Come up to the surface; Slayer Tower is 35 tiles north", PanelText.step("Come up to the surface; Slayer Tower is 35 tiles north from here", null));
	}

	@Test
	public void everyStateTheAdvisorGivesAWayHasAShortForm()
	{
		assertEquals("carried", PanelText.wayStatus("Xeric's talisman", "carried"));
		assertEquals("in bank", PanelText.wayStatus("Rada's blessing", "in bank"));
		assertEquals("in bank", PanelText.wayStatus("Rada's blessing", "seen in your bank before"));
		assertEquals("not owned", PanelText.wayStatus("Book of the dead", "not owned"));
		assertEquals("in house", PanelText.wayStatus("House: Kourend Portal", "in your house"));
		assertEquals("not in house", PanelText.wayStatus("House: Kourend Portal", "not in your house"));
		assertEquals("no quick way home", PanelText.wayStatus("House: Fairy ring", "in your house (no quick way home)"));
		assertEquals("locked", PanelText.wayStatus("Fairy ring CKS", "fairy rings locked (Fairytale II + staff)"));
		assertEquals("standard spellbook", PanelText.wayStatus("Kourend Castle Teleport", "needs the standard spellbook"));
		assertEquals("needs 66 Magic", PanelText.wayStatus("Desert Teleport", "needs 66 Magic (you have 61)"));
		assertEquals("needs Tree Gnome Village", PanelText.wayStatus("Spirit tree", "needs Tree Gnome Village"));
		assertEquals("spell", PanelText.wayStatus("Varrock Teleport", "spell"));
		assertEquals("", PanelText.wayStatus("Varrock Teleport", null));
	}

	@Test
	public void aStateThatOnlyRepeatsTheWaysNameIsLeftOut()
	{
		assertEquals("", PanelText.wayStatus("Fairy ring DLQ", "fairy rings"));
		assertEquals("", PanelText.wayStatus("House: Fairy ring", "fairy rings"));
		assertEquals("", PanelText.wayStatus("Spirit tree", "spirit tree"));
	}

	@Test
	public void theTooltipOfAWaySaysHowFarItLandsAndItsStateInFull()
	{
		assertEquals("Lands you there. Carried.", PanelText.wayWhy(1, "carried"));
		assertEquals("A short run from where it lands. Seen in your bank before.", PanelText.wayWhy(2, "seen in your bank before"));
		assertEquals("A long run from where it lands. Needs 66 Magic (have 61).", PanelText.wayWhy(3, "needs 66 Magic (you have 61)"));
		assertEquals("A long run from where it lands. In your house, with no quick way home.", PanelText.wayWhy(3, "in your house (no quick way home)"));
		assertEquals("Lands you there.", PanelText.wayWhy(0, null));
	}

	// ---------------------------------------------------------------- loot and history

	@Test
	public void theTooltipOfADryRowGivesTheRateAndTheCount()
	{
		assertEquals("1/128. Never dropped in 702 kills.", PanelText.dryWhy("1/128", 0, 702));
		assertEquals("1/512. Dropped 2, the last 120 kills ago.", PanelText.dryWhy("1/512", 2, 120));
		assertEquals("Dropped 1, the last 1 kill ago.", PanelText.dryWhy("", 1, 1));
	}

	@Test
	public void theRestOfATasksHistoryGoesInItsTooltip()
	{
		TaskStats t = new TaskStats();
		assertNull(PanelText.historyWhy(t));
		t.setPoints(162);
		t.setPointSamples(9);
		t.setSkips(2);
		t.setPointsSpent(60);
		t.setBestKph(301);
		t.setCannonKph(318);
		t.setPlainKph(262);
		t.setSuperiors(9);
		assertEquals("+18 points a task (9 recorded). Skipped 2x, 60 points. Best run 301/h. Cannon 318/h, 262/h without. 9 superiors.", PanelText.historyWhy(t));
	}

	// ---------------------------------------------------------------- general

	@Test
	public void tidyTakesOutTheFillerAndKeepsTheRest()
	{
		assertEquals("Walk 12 tiles", PanelText.tidy("Walk 12 tiles from here"));
		assertEquals("no teleport", PanelText.tidy("no teleport you own"));
		assertEquals("62 Agility (have 58)", PanelText.tidy("62 Agility (you have 58)"));
		assertEquals("Use the ring (in your bank)", PanelText.tidy("Use the ring (it is in your bank)"));
		assertEquals("", PanelText.tidy(null));
		assertEquals("Nothing to take out", PanelText.tidy("Nothing to take out"));
	}

	@Test
	public void aSentenceStartsWithACapitalAndEndsWithAStop()
	{
		assertEquals("Stops the stat drain.", PanelText.sentence("stops the stat drain"));
		assertEquals("Already one.", PanelText.sentence(" Already one. "));
		assertEquals("", PanelText.sentence(null));
		assertEquals("", PanelText.sentence("  "));
	}

	@Test
	public void aShortTooltipIsLeftAsItIs()
	{
		assertEquals("Only multicombat spots.", PanelText.tooltip("Only multicombat spots."));
		assertNull(PanelText.tooltip(null));
		assertNull(PanelText.tooltip(""));
		assertEquals("<html>already</html>", PanelText.tooltip("<html>already</html>"));
	}

	@Test
	public void aLongTooltipIsBrokenIntoLinesAndKeepsEveryWord()
	{
		String text = "Ranked for your account: quests, levels, teleports, the trip from where you stand, your own rates. Best first.";
		String shown = PanelText.tooltip(text);
		assertTrue(shown.startsWith("<html>") && shown.endsWith("</html>"));
		String inner = shown.substring(6, shown.length() - 7);
		for (String line : inner.split("<br>"))
		{
			assertTrue(line, line.length() <= 52);
		}
		assertEquals(text, inner.replace("<br>", " "));
	}

	@Test
	public void aLongTooltipCannotCarryMarkup()
	{
		String shown = PanelText.tooltip("A report with <b>markup</b> & more, long enough to be broken into more than one line.");
		assertFalse(shown.contains("<b>"));
		assertTrue(shown.contains("&lt;b&gt;markup&lt;/b&gt; &amp; more"));
	}

	@Test
	public void aSpotSaysWhatItHoldsWhenThatIsNotTheTasksOwnMonster()
	{
		// the Basilisk Knights' rooms on a Basilisks task: the card names them
		assertEquals("20 Basilisk Knights", PanelText.spotHolds("20 Basilisk Knights", "Basilisks"));
		assertNull(PanelText.spotHolds("12 Basilisks", "Basilisks"));
		assertNull(PanelText.spotHolds("8 Basilisks", "Basilisks"));
		// other kinds that count for a task
		assertEquals("18 Mutated Bloodvelds", PanelText.spotHolds("18 Mutated Bloodvelds", "Bloodveld"));
		assertEquals("18 warped", PanelText.spotHolds("18 warped", "Jellies"));
		assertEquals("1 Vorkath", PanelText.spotHolds("1 Vorkath", "Blue dragons"));
		assertEquals("1 shellbane gryphon", PanelText.spotHolds("1 shellbane gryphon", "Gryphons"));
		// several kinds, each with its number, are said as they are
		assertEquals("5 Adults, 3 Babies", PanelText.spotHolds("5 Adults, 3 Babies", "Blue dragons"));
		assertEquals("93 Dagannoth, 3 Dagannoth Kings", PanelText.spotHolds("93 Dagannoth, 3 Dagannoth Kings", "Dagannoth"));
		// the ordinary kind under another word says nothing the count does not
		assertNull(PanelText.spotHolds("8 regular", "Banshees"));
		assertNull(PanelText.spotHolds("14 aberrant", "Aberrant spectres"));
		assertNull(PanelText.spotHolds("10 Fire giants", "Fire giants"));
		assertNull(PanelText.spotHolds("7", "Fire giants"));
		assertNull(PanelText.spotHolds("", "Basilisks"));
		assertNull(PanelText.spotHolds(null, "Basilisks"));
		assertNull(PanelText.spotHolds("20 Basilisk Knights", null));
	}

	@Test
	public void jormungandsPrisonHasItsQuestAndItsWaysIn()
	{
		TravelData travel = new TravelData(new Gson());
		travel.load();
		TravelData.Entry knights = travel.find("Jormungand's Prison southern rooms");
		assertNotNull(knights);
		assertTrue(knights == travel.find("Jormungand's Prison eastern rooms"));
		assertEquals(1, knights.getRequires().size());
		assertEquals("THE_FREMENNIK_EXILES", knights.getRequires().get(0).getQuest());
		// the quest is one the client knows by that name
		assertNotNull(net.runelite.api.Quest.valueOf(knights.getRequires().get(0).getQuest()));
		assertTrue(knights.getTeleports().size() >= 2);
		// the Fremennik Slayer Dungeon keeps its own entry
		assertTrue(knights != travel.find("Fremennik Slayer Dungeon"));
	}
}
