package com.slayersuite.card;

import com.slayersuite.history.SuperiorMath;
import com.slayersuite.task.TaskModifier;
import com.slayersuite.trip.TripMath;
import java.util.ArrayList;
import java.util.List;
import lombok.Value;

/**
 * The plugin's take on each task Mortimer offers: kills to expect, the time they take at your
 * rate, the xp and gp they bring, what the bonus is worth, and an order, by rates or by time.
 * Pure, so it is tested without a client.
 */
public final class TaskChoiceMath
{
	/** A superior per this many kills with the unlock, and once the elite Combat Achievements tier is done. */
	public static final double SUPERIOR_EVERY = 200;
	public static final double SUPERIOR_EVERY_ELITE = 150;
	/**
	 * What a bonus Slayer point weighs against xp when the options are ordered: a 30-point skip
	 * spares you a task you would rather not do, worth about a third of a typical task's xp.
	 */
	public static final double XP_PER_POINT = 500;
	/** What an extra unique from a boosted superior table weighs: a few hours of slaying. */
	public static final double XP_PER_UNIQUE = 150_000;
	/** A better clue chance counts as a small flat extra, a couple of clues over the task. */
	public static final double CLUE_BOOST_XP = 4_000;
	/** Kills per hour stood in for a task you have no history on, kept low so measured tasks rank above guesses. */
	public static final double FALLBACK_KPH = 60;
	/** Tasks to finish with Mortimer before he offers a third one to choose from, as his screen says. */
	public static final int THIRD_CHOICE_AT = 50;
	/** Two tasks count as equally quick when the slower one takes at most a tenth longer, or at most a minute longer. */
	public static final double CLOSE_SHARE = 0.10;
	public static final double CLOSE_HOURS = 1 / 60.0;

	private TaskChoiceMath()
	{
	}

	/** What the account knows about one task: its own rates when it has them, the wiki's xp per kill otherwise. */
	@Value
	public static class Rates
	{
		/** Measured from your own history; false when the numbers are the wiki's. */
		boolean own;
		double killsPerHour;
		double xpPerKill;
		double gpPerKill;
		int tasksDone;

		public static Rates wiki(double xpPerKill)
		{
			return new Rates(false, 0, Math.max(0, xpPerKill), 0, 0);
		}
	}

	/** The plugin's take on one offered task. */
	@Value
	public static class Take
	{
		TaskChoiceOption option;
		Rates rates;
		/** Kills to expect, the Assigned bonus included; 0 when the amount was not read. */
		double kills;
		/** Hours at your rate (or the stand-in rate when estimated); -1 when the kills are unknown. */
		double hours;
		/** Slayer xp over the task, the xp bonus included, and the part the bonus adds. */
		double xp;
		double extraXp;
		double gp;
		double bonusPoints;
		/** Superiors to expect over the task; 0 without the unlock or a superior for the task. */
		double superiors;
		/** Per superior, boosted when the bonus is the superior chance. */
		double heartOrGem;
		double anyUnique;
		/** Chance of at least one unique over the task, and the uniques the boost adds on average. */
		double uniqueChance;
		double extraUniques;
		/** xp-equivalent per hour: what the options are ordered on when the pick goes by rates. */
		double score;
		/** The rate is the stand-in, not yours. */
		boolean estimated;
		boolean hasSuperior;
		boolean superiorsUnlocked;
		boolean eliteTier;
		/** The task's Slayer requirement the superior tables were built with. */
		int slayerReq;
	}

	/** One option worked through. slayerReq is the task's Slayer requirement for the superior tables. */
	public static Take take(TaskChoiceOption o, Rates r, int slayerReq, boolean hasSuperior, boolean superiorsUnlocked, boolean eliteTier)
	{
		TaskModifier mod = o.bonus();
		double kills = o.expectedKills();
		boolean estimated = !r.isOwn() || r.getKillsPerHour() <= 0;
		double kph = estimated ? FALLBACK_KPH : r.getKillsPerHour();
		double hours = kills > 0 ? kills / kph : -1;
		double xpFactor = mod.getKind() == TaskModifier.Kind.XP_BOOST ? mod.factor() : 1;
		double xpPlain = kills * Math.max(0, r.getXpPerKill());
		double xp = xpPlain * xpFactor;
		double gp = r.isOwn() ? kills * Math.max(0, r.getGpPerKill()) : 0;
		double bonusPoints = mod.getKind() == TaskModifier.Kind.POINTS ? mod.getValue() : 0;
		double superiors = hasSuperior && superiorsUnlocked && kills > 0 ? kills / (eliteTier ? SUPERIOR_EVERY_ELITE : SUPERIOR_EVERY) : 0;
		int boost = mod.getKind() == TaskModifier.Kind.SUPERIOR_CHANCE ? Math.max(0, mod.getValue()) : 0;
		double heartOrGem = hasSuperior ? SuperiorMath.heartOrGem(slayerReq, boost) : 0;
		double anyUnique = hasSuperior ? SuperiorMath.anyUnique(slayerReq, boost) : 0;
		double uniqueChance = superiors > 0 ? 1 - Math.exp(-superiors * anyUnique) : 0;
		double extraUniques = superiors > 0 && boost > 0 ? superiors * (anyUnique - SuperiorMath.anyUnique(slayerReq, 0)) : 0;
		double worth = xp + bonusPoints * XP_PER_POINT + extraUniques * XP_PER_UNIQUE + (mod.getKind() == TaskModifier.Kind.CLUES ? CLUE_BOOST_XP : 0);
		double score = hours > 0 ? worth / hours : 0;
		return new Take(o, r, kills, hours, xp, xp - xpPlain, gp, bonusPoints, superiors, heartOrGem, anyUnique, uniqueChance, extraUniques, score, estimated, hasSuperior, superiorsUnlocked, eliteTier, Math.max(1, Math.min(99, slayerReq)));
	}

	/** Best first; at an equal score the one measured on your own history comes before a guess, then screen order holds. */
	public static List<Take> rank(List<Take> takes)
	{
		List<Take> out = new ArrayList<>(takes);
		out.sort((a, b) ->
		{
			int byScore = Double.compare(b.getScore(), a.getScore());
			return byScore != 0 ? byScore : Boolean.compare(a.isEstimated(), b.isEstimated());
		});
		return out;
	}

	/** The word drawn on an option: BEST on the top one when there is a choice and something to go on, 2ND and 3RD after it. */
	public static String verdict(int rank, int count, double score)
	{
		if (count < 2 || score <= 0)
		{
			return "";
		}
		switch (rank)
		{
			case 0: return "BEST";
			case 1: return "2ND";
			case 2: return "3RD";
			default: return "";
		}
	}

	/** Tasks still to finish with Mortimer before the third choice; 0 once it is there. Three tasks on offer mean it is, whatever the count says. */
	public static int tasksToThirdChoice(int finished, int offered)
	{
		return offered >= 3 ? 0 : Math.max(0, THIRD_CHOICE_AT - Math.max(0, finished));
	}

	/** True when the setting orders the options by time: always, or while the third choice is still ahead. */
	public static boolean byTime(TaskChoicePick pick, int tasksToGo)
	{
		if (pick == TaskChoicePick.BEST_RATES)
		{
			return false;
		}
		return pick == TaskChoicePick.ALWAYS_QUICKEST || tasksToGo > 0;
	}

	/**
	 * "5 more tasks unlock a third choice": why the quick task is the pick. Null unless the setting
	 * is the one that stops at the unlock and the unlock is still ahead.
	 */
	public static String unlockLine(TaskChoicePick pick, int tasksToGo)
	{
		if (pick == TaskChoicePick.BEST_RATES || pick == TaskChoicePick.ALWAYS_QUICKEST || tasksToGo <= 0)
		{
			return null;
		}
		return tasksToGo == 1 ? "1 more task unlocks a third choice" : tasksToGo + " more tasks unlock a third choice";
	}

	/** True when two times in hours are close enough to count as equally quick. */
	public static boolean equallyQuick(double a, double b)
	{
		double quick = Math.min(a, b);
		double slow = Math.max(a, b);
		return slow - quick <= CLOSE_HOURS || slow <= quick * (1 + CLOSE_SHARE);
	}

	/**
	 * Quickest first, by the hours of each take. A task about as quick as the quickest one left is
	 * weighed against it on rates, as rank does, so a small difference in time never decides on its
	 * own. Tasks with no time (the amount was not read) come last.
	 */
	public static List<Take> rankByTime(List<Take> takes)
	{
		List<Take> left = new ArrayList<>();
		List<Take> untimed = new ArrayList<>();
		for (Take t : takes)
		{
			(t.getHours() > 0 ? left : untimed).add(t);
		}
		if (guessed(takes))
		{
			// a time worked out from a stand-in rate says nothing: the kills are what is known
			left.sort((a, b) -> Double.compare(a.getKills(), b.getKills()));
			List<Take> byKills = new ArrayList<>(left);
			byKills.addAll(rank(untimed));
			return byKills;
		}
		// at equal rates the quicker one comes first, then screen order
		left.sort((a, b) -> Double.compare(a.getHours(), b.getHours()));
		List<Take> out = new ArrayList<>();
		while (!left.isEmpty())
		{
			double quickest = left.get(0).getHours();
			List<Take> close = new ArrayList<>();
			for (Take t : left)
			{
				if (equallyQuick(t.getHours(), quickest))
				{
					close.add(t);
				}
			}
			Take next = rank(close).get(0);
			out.add(next);
			left.remove(next);
		}
		out.addAll(rank(untimed));
		return out;
	}

	/**
	 * True when one of the offered tasks has no rate of your own, so its time is only the stand-in rate's. Times
	 * cannot be compared then, and the order by time goes by kills.
	 */
	public static boolean guessed(List<Take> takes)
	{
		for (Take t : takes)
		{
			if (t.getHours() > 0 && t.isEstimated())
			{
				return true;
			}
		}
		return false;
	}

	/** The least time among the takes that have one, in hours; -1 when none has. */
	public static double quickest(List<Take> takes)
	{
		double least = -1;
		for (Take t : takes)
		{
			if (t.getHours() > 0 && (least < 0 || t.getHours() < least))
			{
				least = t.getHours();
			}
		}
		return least;
	}

	/**
	 * The word drawn on an option when the order is by time: QUICKEST on the top one, 2ND and 3RD
	 * after it. The top one reads BEST when a task a little quicker gave way to it on rates, since
	 * it is then not the quickest. Nothing without a choice, or for a task with no time.
	 */
	public static String verdictByTime(int rank, int count, double hours, double quickest)
	{
		if (count < 2 || hours <= 0)
		{
			return "";
		}
		switch (rank)
		{
			case 0: return hours <= quickest ? "QUICKEST" : "BEST";
			case 1: return "2ND";
			case 2: return "3RD";
			default: return "";
		}
	}

	/** The word for each option, in the order given: by time when byTime, else by rates. */
	public static List<String> verdicts(List<Take> takes, boolean byTime)
	{
		List<Take> ranked = byTime ? rankByTime(takes) : rank(takes);
		double quickest = quickest(takes);
		boolean byKills = byTime && guessed(takes);
		List<String> out = new ArrayList<>();
		for (Take t : takes)
		{
			int at = ranked.indexOf(t);
			String word = byTime ? verdictByTime(at, ranked.size(), t.getHours(), quickest) : verdict(at, ranked.size(), t.getScore());
			// without a time to go by, the top one is the one with the fewest kills, and says so
			out.add(byKills && at == 0 && !word.isEmpty() ? "FEWEST" : word);
		}
		return out;
	}

	/** True for the word on the top option, whichever way it was picked. */
	public static boolean isPick(String verdict)
	{
		return "BEST".equals(verdict) || "QUICKEST".equals(verdict) || "FEWEST".equals(verdict);
	}

	/** "32m", "1h 15m": hours to the nearest minute. "under 1m" below half a minute; "--" when unknown. */
	public static String time(double hours)
	{
		if (hours < 0)
		{
			return "--";
		}
		long min = Math.round(hours * 60);
		if (min < 1)
		{
			return "under 1m";
		}
		return min < 60 ? min + "m" : hoursAndMinutes(min);
	}

	/** "25 min", "1h 5m": hours to the nearest minute, for a stretch of time inside a sentence. */
	public static String minutes(double hours)
	{
		long min = Math.round(Math.abs(hours) * 60);
		return min < 60 ? min + " min" : hoursAndMinutes(min);
	}

	private static String hoursAndMinutes(long min)
	{
		return (min / 60) + "h " + (min % 60) + "m";
	}

	/**
	 * Where boxes go along one axis, in screen order: each at the place it asks for, never closer
	 * than gap to the one before it, and all of them inside 0..limit when they fit there together.
	 */
	public static int[] place(int[] wanted, int[] sizes, int gap, int limit)
	{
		int n = wanted.length;
		int[] at = new int[n];
		for (int i = 0; i < n; i++)
		{
			at[i] = Math.max(0, wanted[i]);
			if (i > 0 && at[i] < at[i - 1] + sizes[i - 1] + gap)
			{
				at[i] = at[i - 1] + sizes[i - 1] + gap;
			}
		}
		// the last one over the edge: move it in, and the ones before it just enough to keep the gap
		int end = limit;
		for (int i = n - 1; i >= 0; i--)
		{
			if (at[i] + sizes[i] > end)
			{
				at[i] = Math.max(0, end - sizes[i]);
			}
			end = at[i] - gap;
		}
		return at;
	}

	/** "52k xp/h" style rate of the take at its hours; "--" without them. */
	public static String perHour(double total, double hours)
	{
		return hours > 0 ? TripMath.formatK(Math.round(total / hours)) : "--";
	}

	/** The lines that say what the bonus is worth, in the plugin's words. Empty without a bonus. */
	public static List<String> bonusLines(Take t)
	{
		List<String> out = new ArrayList<>();
		TaskModifier mod = t.getOption().bonus();
		switch (mod.getKind())
		{
			case POINTS:
				out.add((mod.getValue() < 0 ? "" : "+") + mod.getValue() + " Slayer points at the end");
				break;
			case XP_BOOST:
				out.add(mod.label() + (t.getExtraXp() > 0 ? ": about +" + TripMath.formatK(Math.round(t.getExtraXp())) + " xp this task" : ""));
				break;
			case QUANTITY:
			{
				String what = (mod.getValue() < 0 ? "" : "+") + mod.getValue() + " kills";
				if (t.getHours() > 0 && !t.isEstimated() && t.getKills() > 0)
				{
					double perKill = t.getHours() / t.getKills();
					double extra = Math.abs(mod.getValue()) * perKill;
					out.add(what + ": " + (Math.round(extra * 60) < 1 ? "under 1 min" : "about " + minutes(extra)) + (mod.getValue() < 0 ? " less" : " more"));
				}
				else
				{
					out.add(what);
				}
				break;
			}
			case SUPERIOR_CHANCE:
				if (!t.isHasSuperior())
				{
					out.add(mod.label() + ", but this task has no superior");
				}
				else if (!t.isSuperiorsUnlocked())
				{
					out.add(mod.label() + ", superiors not unlocked");
				}
				else
				{
					int req = t.getSlayerReq();
					out.add("Heart or gem " + SuperiorMath.odds(t.getHeartOrGem()) + " per superior, plain " + SuperiorMath.odds(SuperiorMath.heartOrGem(req, 0)));
					out.add("About " + String.format(java.util.Locale.ROOT, "%.1f", t.getSuperiors()) + " superiors this task at 1/" + (t.isEliteTier() ? "150" : "200")
						+ ", " + Math.round(t.getUniqueChance() * 100) + "% for a unique");
				}
				break;
			case CLUES:
			case UNKNOWN:
				out.add(mod.label());
				break;
			default:
				break;
		}
		return out;
	}
}
