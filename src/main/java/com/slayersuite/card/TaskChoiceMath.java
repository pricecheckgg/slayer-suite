package com.slayersuite.card;

import com.slayersuite.history.SuperiorMath;
import com.slayersuite.task.TaskModifier;
import com.slayersuite.trip.TripMath;
import java.util.ArrayList;
import java.util.List;
import lombok.Value;

/**
 * The plugin's take on each task Mortimer offers: kills to expect, the time they take at your
 * rate, the xp and gp they bring, what the bonus is worth, and an order. Pure, so it is tested
 * without a client.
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
		/** xp-equivalent per hour: the order the options are shown in. */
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
