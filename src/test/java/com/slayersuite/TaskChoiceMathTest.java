package com.slayersuite;

import com.slayersuite.card.TaskChoiceMath;
import com.slayersuite.card.TaskChoiceMath.Rates;
import com.slayersuite.card.TaskChoiceMath.Take;
import com.slayersuite.card.TaskChoiceOption;
import com.slayersuite.history.SuperiorMath;
import com.slayersuite.task.TaskModifier;
import java.awt.Rectangle;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
}
