package com.slayersuite;

import com.slayersuite.card.TaskChoiceMath;
import com.slayersuite.card.TaskChoiceMath.Rates;
import com.slayersuite.card.TaskChoiceMath.Take;
import com.slayersuite.card.TaskChoiceOption;
import com.slayersuite.card.TaskChoicePick;
import com.slayersuite.history.SuperiorMath;
import com.slayersuite.task.TaskModifier;
import java.awt.Rectangle;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TaskChoiceMathTest
{
	private static final Rectangle BOX = new Rectangle(0, 0, 10, 10);

	private static TaskChoiceOption option(String name, int min, int max, TaskModifier.Kind kind, int value)
	{
		return new TaskChoiceOption(name, name.toLowerCase(), min, max, TaskModifier.of(kind, value, value < 0), BOX);
	}

	/** 180 wyrms an hour at 70 xp and 900 gp a kill, 7 tasks done. */
	private static final Rates WYRMS = new Rates(true, 180, 70, 900, 7);

	@Test
	public void killsTimeXpAndGpAtYourRate()
	{
		Take t = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.NONE, 0), WYRMS, 62, true, true, false);
		assertEquals(225, t.getKills(), 1e-9);
		assertEquals(1.25, t.getHours(), 1e-9);
		assertEquals(225 * 70, t.getXp(), 1e-9);
		assertEquals(0, t.getExtraXp(), 1e-9);
		assertEquals(225 * 900, t.getGp(), 1e-9);
		assertFalse(t.isEstimated());
		assertEquals("1h 15m", TaskChoiceMath.time(t.getHours()));
		assertEquals("12k", TaskChoiceMath.perHour(t.getXp(), t.getHours()));
		assertEquals("1.6k", TaskChoiceMath.perHour(2000, 1.25));
		// the score is xp-equivalent per hour: here xp per hour alone
		assertEquals(180 * 70, t.getScore(), 1e-9);
	}

	@Test
	public void theAssignedBonusChangesTheKillsAndTheTime()
	{
		Take more = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.QUANTITY, 75), WYRMS, 62, true, true, false);
		assertEquals(300, more.getKills(), 1e-9);
		assertEquals(300 / 180.0, more.getHours(), 1e-9);
		Take fewer = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.QUANTITY, -20), WYRMS, 62, true, true, false);
		assertEquals(205, fewer.getKills(), 1e-9);
		// a longer or shorter task at the same rate keeps the same score
		assertEquals(more.getScore(), fewer.getScore(), 1e-6);
		assertEquals(Arrays.asList("+75 kills: about 25 min more"), TaskChoiceMath.bonusLines(more));
		assertEquals(Arrays.asList("-20 kills: about 7 min less"), TaskChoiceMath.bonusLines(fewer));
	}

	@Test
	public void theXpBonusAddsItsShare()
	{
		Take t = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.XP_BOOST, 75), WYRMS, 62, true, true, false);
		assertEquals(225 * 70 * 1.75, t.getXp(), 1e-9);
		assertEquals(225 * 70 * 0.75, t.getExtraXp(), 1e-9);
		assertEquals(180 * 70 * 1.75, t.getScore(), 1e-6);
		assertEquals(Arrays.asList("+75% Slayer XP: about +11k xp this task"), TaskChoiceMath.bonusLines(t));
	}

	@Test
	public void pointsWeighAgainstXpAtTheStatedRate()
	{
		Take t = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.POINTS, 40), WYRMS, 62, true, true, false);
		assertEquals(40, t.getBonusPoints(), 0.0);
		assertEquals((225 * 70 + 40 * TaskChoiceMath.XP_PER_POINT) / 1.25, t.getScore(), 1e-6);
		assertEquals(Arrays.asList("+40 Slayer points at the end"), TaskChoiceMath.bonusLines(t));
	}

	@Test
	public void superiorBoostGivesTheOddsPerSuperiorAndTheSuperiorsToExpect()
	{
		Take t = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.SUPERIOR_CHANCE, 265), WYRMS, 62, true, true, false);
		assertEquals(225 / 200.0, t.getSuperiors(), 1e-9);
		assertEquals(SuperiorMath.heartOrGem(62, 265), t.getHeartOrGem(), 0.0);
		assertEquals(SuperiorMath.anyUnique(62, 265), t.getAnyUnique(), 0.0);
		assertEquals(1 - Math.exp(-(225 / 200.0) * SuperiorMath.anyUnique(62, 265)), t.getUniqueChance(), 1e-12);
		assertEquals((225 / 200.0) * (SuperiorMath.anyUnique(62, 265) - SuperiorMath.anyUnique(62, 0)), t.getExtraUniques(), 1e-12);
		assertEquals(62, t.getSlayerReq());
		assertEquals(Arrays.asList(
			"Heart or gem 1/198 per superior, plain 1/724",
			"About 1.1 superiors this task at 1/200, 5% for a unique"), TaskChoiceMath.bonusLines(t));
		// the elite Combat Achievements tier makes it one in 150
		Take elite = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.SUPERIOR_CHANCE, 265), WYRMS, 62, true, true, true);
		assertEquals(225 / 150.0, elite.getSuperiors(), 1e-9);
		assertTrue(TaskChoiceMath.bonusLines(elite).get(1).contains("at 1/150"));
		assertTrue(elite.getScore() > t.getScore());
	}

	@Test
	public void superiorBoostOnTheWrongTaskSaysSo()
	{
		Take none = TaskChoiceMath.take(option("Birds", 50, 100, TaskModifier.Kind.SUPERIOR_CHANCE, 265), WYRMS, 1, false, true, false);
		assertEquals(0, none.getSuperiors(), 0.0);
		assertEquals(0, none.getExtraUniques(), 0.0);
		assertEquals(Arrays.asList("+265% Superior unique chance, but this task has no superior"), TaskChoiceMath.bonusLines(none));
		Take locked = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.SUPERIOR_CHANCE, 265), WYRMS, 62, true, false, false);
		assertEquals(0, locked.getSuperiors(), 0.0);
		assertEquals(Arrays.asList("+265% Superior unique chance, superiors not unlocked"), TaskChoiceMath.bonusLines(locked));
	}

	@Test
	public void cluesAreJustTheLabel()
	{
		Take t = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.CLUES, 150), WYRMS, 62, true, true, false);
		assertEquals(Arrays.asList("+150% Clue chance"), TaskChoiceMath.bonusLines(t));
		assertEquals((225 * 70 + TaskChoiceMath.CLUE_BOOST_XP) / 1.25, t.getScore(), 1e-6);
		Take plain = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.NONE, 0), WYRMS, 62, true, true, false);
		assertTrue(TaskChoiceMath.bonusLines(plain).isEmpty());
	}

	@Test
	public void withoutHistoryTheWikiRateStandsInAndRanksBelowMeasuredTasks()
	{
		Take guess = TaskChoiceMath.take(option("Bloodveld", 150, 200, TaskModifier.Kind.XP_BOOST, 75), Rates.wiki(120), 50, true, true, false);
		assertTrue(guess.isEstimated());
		assertEquals(175 / TaskChoiceMath.FALLBACK_KPH, guess.getHours(), 1e-9);
		assertEquals(175 * 120 * 1.75, guess.getXp(), 1e-9);
		assertEquals(0, guess.getGp(), 0.0);
		// a longer or shorter task shows no minutes when the rate is a guess
		Take more = TaskChoiceMath.take(option("Bloodveld", 150, 200, TaskModifier.Kind.QUANTITY, 75), Rates.wiki(120), 50, true, true, false);
		assertEquals(Arrays.asList("+75 kills"), TaskChoiceMath.bonusLines(more));
		// 120 xp a kill at the stand-in 60/h with +75% comes to the same 12.6k/h as the measured wyrms: the tie goes to what you have done
		assertEquals(12_600, guess.getScore(), 1e-6);
		Take measured = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.NONE, 0), WYRMS, 62, true, true, false);
		assertEquals(12_600, measured.getScore(), 1e-6);
		List<Take> ranked = TaskChoiceMath.rank(Arrays.asList(guess, measured));
		assertEquals("Wyrms", ranked.get(0).getOption().getName());
		// a clearly better guess still comes first
		Take better = TaskChoiceMath.take(option("Bloodveld", 150, 200, TaskModifier.Kind.XP_BOOST, 75), Rates.wiki(400), 50, true, true, false);
		assertEquals("Bloodveld", TaskChoiceMath.rank(Arrays.asList(measured, better)).get(0).getOption().getName());
	}

	@Test
	public void noAmountMeansNoTimeAndNoScore()
	{
		Take t = TaskChoiceMath.take(option("Wyrms", 0, 0, TaskModifier.Kind.POINTS, 40), WYRMS, 62, true, true, false);
		assertEquals(0, t.getKills(), 0.0);
		assertEquals(-1, t.getHours(), 0.0);
		assertEquals(0, t.getScore(), 0.0);
		assertEquals("--", TaskChoiceMath.time(t.getHours()));
		assertEquals("--", TaskChoiceMath.perHour(t.getXp(), t.getHours()));
	}

	@Test
	public void rankingAndVerdicts()
	{
		Take points = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.POINTS, 40), WYRMS, 62, true, true, false);
		Take xp = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.XP_BOOST, 75), WYRMS, 62, true, true, false);
		Take plain = TaskChoiceMath.take(option("Wyrms", 200, 250, TaskModifier.Kind.NONE, 0), WYRMS, 62, true, true, false);
		List<Take> ranked = TaskChoiceMath.rank(Arrays.asList(plain, points, xp));
		// +40 points at 500 xp each (20k over 1.25 h) beats +75% xp (11.8k) here; plain comes last
		assertEquals(TaskModifier.Kind.POINTS, ranked.get(0).getOption().bonus().getKind());
		assertEquals(TaskModifier.Kind.XP_BOOST, ranked.get(1).getOption().bonus().getKind());
		assertEquals(TaskModifier.Kind.NONE, ranked.get(2).getOption().bonus().getKind());
		assertEquals("BEST", TaskChoiceMath.verdict(0, 3, ranked.get(0).getScore()));
		assertEquals("2ND", TaskChoiceMath.verdict(1, 3, ranked.get(1).getScore()));
		assertEquals("3RD", TaskChoiceMath.verdict(2, 3, ranked.get(2).getScore()));
		assertEquals("", TaskChoiceMath.verdict(3, 4, 1));
		// one option is no choice, and nothing to go on is no verdict
		assertEquals("", TaskChoiceMath.verdict(0, 1, 100));
		assertEquals("", TaskChoiceMath.verdict(0, 3, 0));
		// equal scores keep their screen order
		List<Take> same = TaskChoiceMath.rank(Arrays.asList(plain, plain));
		assertEquals(plain, same.get(0));
	}

	@Test
	public void wordsForTimes()
	{
		assertEquals("25 min", TaskChoiceMath.minutes(25 / 60.0));
		assertEquals("1h 5m", TaskChoiceMath.minutes(65 / 60.0));
		assertEquals("2h 0m", TaskChoiceMath.time(2));
		assertEquals("1h 15m", TaskChoiceMath.time(1.25));
		assertEquals("--", TaskChoiceMath.time(-1));
	}

	@Test
	public void timesRoundToTheNearestMinute()
	{
		// 27.5 kills at 836 an hour is 1 minute 58 seconds, and 215 at 406 is 31 minutes 46 seconds: both used to lose their seconds
		assertEquals("2m", TaskChoiceMath.time(27.5 / 836));
		assertEquals("32m", TaskChoiceMath.time(215 / 406.0));
		assertEquals("1m", TaskChoiceMath.time(80 / 3600.0));
		assertEquals("2m", TaskChoiceMath.time(100 / 3600.0));
		assertEquals("1m", TaskChoiceMath.time(45 / 3600.0));
		// the last minute of an hour rounds into the next one
		assertEquals("59m", TaskChoiceMath.time(59.4 / 60));
		assertEquals("1h 0m", TaskChoiceMath.time(59.6 / 60));
		assertEquals("1h 1m", TaskChoiceMath.time(60.6 / 60));
		// never "0m"
		assertEquals("under 1m", TaskChoiceMath.time(20 / 3600.0));
		assertEquals("under 1m", TaskChoiceMath.time(0));
		// a bonus too small to make a minute says so as well
		Take quick = TaskChoiceMath.take(option("Crawling Hands", 35, 50, TaskModifier.Kind.QUANTITY, 3), new Rates(true, 836, 17, 90, 3), 5, true, true, false);
		assertEquals(Arrays.asList("+3 kills: under 1 min more"), TaskChoiceMath.bonusLines(quick));
	}

	/** Exactly this many kills at this rate on your own history, with this much xp a kill. */
	private static Take offer(String name, int kills, double killsPerHour, double xpPerKill)
	{
		return TaskChoiceMath.take(option(name, kills, kills, TaskModifier.Kind.NONE, 0), new Rates(true, killsPerHour, xpPerKill, 0, 1), 1, false, false, false);
	}

	/** Seen on Mortimer's screen: dust devils 120 to 180 with +65 at 406 an hour and 79k xp an hour, 1 task done. */
	private static Take dustDevils()
	{
		return TaskChoiceMath.take(option("Dust Devils", 120, 180, TaskModifier.Kind.QUANTITY, 65), new Rates(true, 406, 79_000 / 406.0, 1_100_000 / 406.0, 1), 65, true, true, false);
	}

	/** Beside them: crawling hands 35 to 50 with -15 at 836 an hour and 14k xp an hour, 3 tasks done. */
	private static Take crawlingHands()
	{
		return TaskChoiceMath.take(option("Crawling Hands", 35, 50, TaskModifier.Kind.QUANTITY, -15), new Rates(true, 836, 14_000 / 836.0, 78_000 / 836.0, 3), 5, true, true, false);
	}

	@Test
	public void theNumbersOfTheScreenAsSeen()
	{
		Take dust = dustDevils();
		Take hands = crawlingHands();
		assertEquals(215, dust.getKills(), 1e-9);
		assertEquals("32m", TaskChoiceMath.time(dust.getHours()));
		assertEquals(Arrays.asList("+65 kills: about 10 min more"), TaskChoiceMath.bonusLines(dust));
		// the middle of 35 to 50 is 42.5, so the card's 28 kills are 27.5
		assertEquals(27.5, hands.getKills(), 1e-9);
		assertEquals(28, Math.round(hands.getKills()));
		assertEquals("2m", TaskChoiceMath.time(hands.getHours()));
		assertEquals(Arrays.asList("-15 kills: about 1 min less"), TaskChoiceMath.bonusLines(hands));
	}

	@Test
	public void bestRatesPicksAsBefore()
	{
		List<Take> offered = Arrays.asList(dustDevils(), crawlingHands());
		for (int finished : new int[]{0, 45, 49, 50, 200})
		{
			int toGo = TaskChoiceMath.tasksToThirdChoice(finished, offered.size());
			assertFalse(TaskChoiceMath.byTime(TaskChoicePick.BEST_RATES, toGo));
			assertNull(TaskChoiceMath.unlockLine(TaskChoicePick.BEST_RATES, toGo));
		}
		// 79k xp an hour against 14k
		assertEquals(Arrays.asList("BEST", "2ND"), TaskChoiceMath.verdicts(offered, false));
		assertEquals("Dust Devils", TaskChoiceMath.rank(offered).get(0).getOption().getName());
	}

	@Test
	public void quickestUntilFiftyTasksPicksTheQuickTaskAndSaysWhy()
	{
		List<Take> offered = Arrays.asList(dustDevils(), crawlingHands());
		TaskChoicePick pick = TaskChoicePick.QUICKEST_UNTIL_UNLOCK;
		// 45 finished: 2 minutes beat 32
		int toGo = TaskChoiceMath.tasksToThirdChoice(45, offered.size());
		assertEquals(5, toGo);
		assertTrue(TaskChoiceMath.byTime(pick, toGo));
		assertEquals(Arrays.asList("2ND", "QUICKEST"), TaskChoiceMath.verdicts(offered, TaskChoiceMath.byTime(pick, toGo)));
		assertEquals("Crawling Hands", TaskChoiceMath.rankByTime(offered).get(0).getOption().getName());
		assertEquals("5 more tasks unlock a third choice", TaskChoiceMath.unlockLine(pick, toGo));
		// 49 finished: one to go
		toGo = TaskChoiceMath.tasksToThirdChoice(49, offered.size());
		assertTrue(TaskChoiceMath.byTime(pick, toGo));
		assertEquals("1 more task unlocks a third choice", TaskChoiceMath.unlockLine(pick, toGo));
		// none finished yet
		assertEquals("50 more tasks unlock a third choice", TaskChoiceMath.unlockLine(pick, TaskChoiceMath.tasksToThirdChoice(0, 2)));
		// 50 finished: no line, and the rates decide again
		for (int finished : new int[]{50, 51, 200})
		{
			toGo = TaskChoiceMath.tasksToThirdChoice(finished, offered.size());
			assertEquals(0, toGo);
			assertFalse(TaskChoiceMath.byTime(pick, toGo));
			assertNull(TaskChoiceMath.unlockLine(pick, toGo));
			assertEquals(Arrays.asList("BEST", "2ND"), TaskChoiceMath.verdicts(offered, TaskChoiceMath.byTime(pick, toGo)));
		}
		// a setting that was never stored reads as the default
		assertTrue(TaskChoiceMath.byTime(null, 5));
		assertFalse(TaskChoiceMath.byTime(null, 0));
	}

	@Test
	public void threeTasksOnOfferMeanTheThirdChoiceIsThere()
	{
		// a count that lags behind the game: the screen itself shows the unlock is done
		assertEquals(0, TaskChoiceMath.tasksToThirdChoice(45, 3));
		assertFalse(TaskChoiceMath.byTime(TaskChoicePick.QUICKEST_UNTIL_UNLOCK, TaskChoiceMath.tasksToThirdChoice(45, 3)));
		assertNull(TaskChoiceMath.unlockLine(TaskChoicePick.QUICKEST_UNTIL_UNLOCK, TaskChoiceMath.tasksToThirdChoice(45, 3)));
		// a count below nothing is nothing
		assertEquals(50, TaskChoiceMath.tasksToThirdChoice(-1, 2));
		assertEquals(TaskChoiceMath.THIRD_CHOICE_AT, TaskChoiceMath.tasksToThirdChoice(0, 1));
	}

	@Test
	public void alwaysTheQuickestGoesByTimeWhateverTheCount()
	{
		List<Take> offered = Arrays.asList(dustDevils(), crawlingHands());
		for (int finished : new int[]{0, 45, 49, 50, 200})
		{
			int toGo = TaskChoiceMath.tasksToThirdChoice(finished, offered.size());
			assertTrue(TaskChoiceMath.byTime(TaskChoicePick.ALWAYS_QUICKEST, toGo));
			// the line about the unlock belongs to the default alone
			assertNull(TaskChoiceMath.unlockLine(TaskChoicePick.ALWAYS_QUICKEST, toGo));
		}
		assertEquals(Arrays.asList("2ND", "QUICKEST"), TaskChoiceMath.verdicts(offered, true));
		// three on offer: 10 minutes, 30 and two hours, the slowest with the best rates
		Take ten = offer("Ten", 100, 600, 20);
		Take thirty = offer("Thirty", 300, 600, 50);
		Take hours = offer("Hours", 1200, 600, 100);
		assertEquals(Arrays.asList("3RD", "QUICKEST", "2ND"), TaskChoiceMath.verdicts(Arrays.asList(hours, ten, thirty), true));
		assertEquals(Arrays.asList("BEST", "3RD", "2ND"), TaskChoiceMath.verdicts(Arrays.asList(hours, ten, thirty), false));
	}

	@Test
	public void theSettingReadsAsWritten()
	{
		assertEquals("Quickest until 50 tasks", TaskChoicePick.QUICKEST_UNTIL_UNLOCK.toString());
		assertEquals("Always the quickest", TaskChoicePick.ALWAYS_QUICKEST.toString());
		assertEquals("Best rates", TaskChoicePick.BEST_RATES.toString());
		assertTrue(TaskChoicePick.QUICKEST_UNTIL_UNLOCK.toString().contains(Integer.toString(TaskChoiceMath.THIRD_CHOICE_AT)));
		assertEquals(TaskChoicePick.QUICKEST_UNTIL_UNLOCK, new SlayerSuiteConfig()
		{
		}.taskChoicePick());
	}

	@Test
	public void tasksAboutAsQuickAreDecidedOnRates()
	{
		// 30 minutes against 32: within a tenth, so the better rates decide, and the pick is not called the quickest
		Take quick = offer("Quick", 300, 600, 20);
		Take rich = offer("Rich", 320, 600, 50);
		assertTrue(TaskChoiceMath.equallyQuick(quick.getHours(), rich.getHours()));
		assertEquals(Arrays.asList(rich, quick), TaskChoiceMath.rankByTime(Arrays.asList(quick, rich)));
		assertEquals(Arrays.asList("2ND", "BEST"), TaskChoiceMath.verdicts(Arrays.asList(quick, rich), true));
		// the quicker one with the better rates is both
		Take quickAndRich = offer("Quick", 300, 600, 50);
		Take slowAndPoor = offer("Slow", 320, 600, 20);
		assertEquals(Arrays.asList("2ND", "QUICKEST"), TaskChoiceMath.verdicts(Arrays.asList(slowAndPoor, quickAndRich), true));
		// 30 minutes against 36 is a fifth more: time decides, whatever the rates
		Take slower = offer("Slower", 360, 600, 50);
		assertFalse(TaskChoiceMath.equallyQuick(quick.getHours(), slower.getHours()));
		assertEquals(Arrays.asList("QUICKEST", "2ND"), TaskChoiceMath.verdicts(Arrays.asList(quick, slower), true));
		assertEquals(Arrays.asList("2ND", "BEST"), TaskChoiceMath.verdicts(Arrays.asList(quick, slower), false));
		// 2 minutes against 2.9: almost half as long again, but within a minute
		Take two = offer("Two", 20, 600, 20);
		Take nearlyThree = offer("Nearly three", 29, 600, 50);
		assertTrue(TaskChoiceMath.equallyQuick(two.getHours(), nearlyThree.getHours()));
		assertEquals(Arrays.asList("2ND", "BEST"), TaskChoiceMath.verdicts(Arrays.asList(two, nearlyThree), true));
		// 2 minutes against 3.2 is neither
		assertFalse(TaskChoiceMath.equallyQuick(two.getHours(), offer("Over three", 32, 600, 50).getHours()));
		// the same time: the rates decide and the pick is still the quickest
		Take same = offer("Same", 300, 600, 50);
		assertEquals(Arrays.asList("2ND", "QUICKEST"), TaskChoiceMath.verdicts(Arrays.asList(quick, same), true));
		// the same time and the same rates: screen order
		assertEquals(Arrays.asList("QUICKEST", "2ND"), TaskChoiceMath.verdicts(Arrays.asList(quick, offer("Twin", 300, 600, 20)), true));
	}

	@Test
	public void equallyQuickIsATenthOrAMinute()
	{
		assertTrue(TaskChoiceMath.equallyQuick(30 / 60.0, 32.9 / 60));
		assertTrue(TaskChoiceMath.equallyQuick(32.9 / 60, 30 / 60.0));
		assertFalse(TaskChoiceMath.equallyQuick(30 / 60.0, 33.1 / 60));
		assertTrue(TaskChoiceMath.equallyQuick(5 / 60.0, 5.9 / 60));
		assertFalse(TaskChoiceMath.equallyQuick(5 / 60.0, 6.1 / 60));
		assertTrue(TaskChoiceMath.equallyQuick(1, 1));
	}

	@Test
	public void onlyTasksAboutAsQuickAsTheQuickestAreWeighedOnRates()
	{
		// 30, 32 and 34 minutes with rising rates: 34 is within a tenth of 32 but not of the quickest
		Take a = offer("A", 300, 600, 20);
		Take b = offer("B", 320, 600, 50);
		Take c = offer("C", 340, 600, 100);
		assertEquals(Arrays.asList(b, a, c), TaskChoiceMath.rankByTime(Arrays.asList(a, b, c)));
		assertEquals(Arrays.asList("2ND", "BEST", "3RD"), TaskChoiceMath.verdicts(Arrays.asList(a, b, c), true));
		assertEquals(Arrays.asList("3RD", "2ND", "BEST"), TaskChoiceMath.verdicts(Arrays.asList(a, b, c), false));
		// the order on screen does not change the order by time
		assertEquals(Arrays.asList(b, a, c), TaskChoiceMath.rankByTime(Arrays.asList(c, b, a)));
	}

	@Test
	public void byTimeATaskWithoutHistoryGoesByItsKills()
	{
		// 28 kills with no history: the stand-in rate gives them a time, but the kills are what is known
		Take guess = TaskChoiceMath.take(option("Bloodveld", 28, 28, TaskModifier.Kind.NONE, 0), Rates.wiki(120), 50, true, true, false);
		assertTrue(guess.isEstimated());
		assertEquals(28 / TaskChoiceMath.FALLBACK_KPH, guess.getHours(), 1e-9);
		assertEquals(Arrays.asList("2ND", "FEWEST"), TaskChoiceMath.verdicts(Arrays.asList(dustDevils(), guess), true));
		// 300 kills against about 215 dust devils: the dust devils are fewer
		Take longGuess = TaskChoiceMath.take(option("Bloodveld", 300, 300, TaskModifier.Kind.NONE, 0), Rates.wiki(120), 50, true, true, false);
		assertEquals(Arrays.asList("FEWEST", "2ND"), TaskChoiceMath.verdicts(Arrays.asList(dustDevils(), longGuess), true));
	}

	@Test
	public void byTimeATaskWithNoAmountComesLastWithoutAWord()
	{
		Take unread = TaskChoiceMath.take(option("Wyrms", 0, 0, TaskModifier.Kind.POINTS, 40), WYRMS, 62, true, true, false);
		assertEquals(-1, unread.getHours(), 0.0);
		List<Take> offered = Arrays.asList(unread, dustDevils(), crawlingHands());
		assertEquals("Wyrms", TaskChoiceMath.rankByTime(offered).get(2).getOption().getName());
		assertEquals(Arrays.asList("", "2ND", "QUICKEST"), TaskChoiceMath.verdicts(offered, true));
		assertEquals(crawlingHands().getHours(), TaskChoiceMath.quickest(offered), 0.0);
		assertEquals(-1, TaskChoiceMath.quickest(Arrays.asList(unread)), 0.0);
		// one task is no choice
		assertEquals(Arrays.asList(""), TaskChoiceMath.verdicts(Arrays.asList(crawlingHands()), true));
	}

	@Test
	public void wordsByTime()
	{
		assertEquals("QUICKEST", TaskChoiceMath.verdictByTime(0, 2, 0.5, 0.5));
		assertEquals("BEST", TaskChoiceMath.verdictByTime(0, 2, 0.53, 0.5));
		assertEquals("2ND", TaskChoiceMath.verdictByTime(1, 2, 0.5, 0.5));
		assertEquals("3RD", TaskChoiceMath.verdictByTime(2, 3, 2, 0.5));
		assertEquals("", TaskChoiceMath.verdictByTime(3, 4, 2, 0.5));
		assertEquals("", TaskChoiceMath.verdictByTime(0, 1, 0.5, 0.5));
		assertEquals("", TaskChoiceMath.verdictByTime(0, 2, -1, 0.5));
		assertTrue(TaskChoiceMath.isPick("BEST"));
		assertTrue(TaskChoiceMath.isPick("QUICKEST"));
		assertFalse(TaskChoiceMath.isPick("2ND"));
		assertFalse(TaskChoiceMath.isPick(""));
	}

	@Test
	public void cardsKeepClearOfEachOtherAndOfTheEdge()
	{
		// room for all: each card level with its row, pushed down only by the card above
		assertArrayEquals(new int[]{60, 164, 268}, TaskChoiceMath.place(new int[]{60, 130, 200}, new int[]{100, 100, 100}, 4, 503));
		assertArrayEquals(new int[]{60, 200}, TaskChoiceMath.place(new int[]{60, 200}, new int[]{100, 100}, 4, 503));
		// a taller first card pushes the next one further
		assertArrayEquals(new int[]{60, 176, 280}, TaskChoiceMath.place(new int[]{60, 130, 200}, new int[]{112, 100, 100}, 4, 503));
		// the last one over the edge: all three move up and none covers another
		assertArrayEquals(new int[]{32, 136, 240}, TaskChoiceMath.place(new int[]{60, 130, 200}, new int[]{100, 100, 100}, 4, 340));
		// three cards 236 wide under columns 160 wide, on the narrowest client
		assertArrayEquals(new int[]{0, 240, 480}, TaskChoiceMath.place(new int[]{-18, 142, 302}, new int[]{236, 236, 236}, 4, 765));
		assertArrayEquals(new int[]{49, 289, 529}, TaskChoiceMath.place(new int[]{104, 264, 424}, new int[]{236, 236, 236}, 4, 765));
		// one card over the edge alone
		assertArrayEquals(new int[]{403}, TaskChoiceMath.place(new int[]{450}, new int[]{100}, 4, 503));
		assertArrayEquals(new int[0], TaskChoiceMath.place(new int[0], new int[0], 4, 503));
	}

	@Test
	public void withoutARateOfYourOwnTheFewestKillsArePickedAndSaidSo()
	{
		// a task never done is timed at a stand-in rate, which says nothing about a slow boss task
		Rates none = Rates.wiki(70);
		Take known = TaskChoiceMath.take(option("Wyrms", 40, 60, TaskModifier.Kind.NONE, 0), WYRMS, 62, true, true, false);
		Take unknown = TaskChoiceMath.take(option("Birds", 20, 30, TaskModifier.Kind.NONE, 0), none, 1, false, true, false);
		Take longUnknown = TaskChoiceMath.take(option("Dragons", 200, 250, TaskModifier.Kind.NONE, 0), none, 1, false, true, false);
		assertTrue(unknown.isEstimated());
		assertTrue(TaskChoiceMath.guessed(Arrays.asList(known, unknown)));
		assertFalse(TaskChoiceMath.guessed(Arrays.asList(known, known)));
		assertEquals(Arrays.asList("2ND", "FEWEST"), TaskChoiceMath.verdicts(Arrays.asList(known, unknown), true));
		assertEquals("Birds", TaskChoiceMath.rankByTime(Arrays.asList(known, unknown)).get(0).getOption().getName());
		// the stand-in rate would have made 225 dragons look like under four hours; they come last by kills
		assertEquals(Arrays.asList("FEWEST", "2ND"), TaskChoiceMath.verdicts(Arrays.asList(known, longUnknown), true));
		assertTrue(TaskChoiceMath.isPick("FEWEST"));
		// by rates nothing changes
		assertFalse(TaskChoiceMath.verdicts(Arrays.asList(known, unknown), false).contains("FEWEST"));
	}
}
