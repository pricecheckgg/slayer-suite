package com.slayersuite.ui;

import com.slayersuite.history.TaskStats;
import com.slayersuite.task.TaskTracker;
import com.slayersuite.trip.TripMath;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Value;

/**
 * The words on the side panel: one spelling per unit, and the short form of what the other parts
 * hand over as sentences. Text they word differently one day comes through as it is, in full.
 * Pure, so it can be tested without a client.
 */
public final class PanelText
{
	private static final long HOUR_MS = 3_600_000L;
	private static final Pattern OWN_RATE = Pattern.compile("^(\\d+) kills/h, (\\S+) gp/h for you here$");
	private static final Pattern YOU_HAVE = Pattern.compile("\\(you have (\\d+)\\)");
	private static final int TOOLTIP_LINE = 52;

	private PanelText()
	{
	}

	/** A label, its value and the sentence behind them, which goes in the tooltip. */
	@Value
	public static class Line
	{
		String key;
		String text;
		String why;
	}

	// ---------------------------------------------------------------- units

	/** Coins and xp: 950, 9.6k, 133k, 61.3m, 123m, 1.2b. */
	public static String gp(long n)
	{
		long abs = Math.abs(n);
		if (abs >= 1_000_000_000L)
		{
			return String.format("%.1fb", n / 1_000_000_000.0);
		}
		if (abs >= 100_000_000L)
		{
			return (n / 1_000_000L) + "m";
		}
		return TripMath.formatK(n);
	}

	/** Kills: every one of them up to 9,999, then 48k and 1.2m. */
	public static String count(long n)
	{
		return Math.abs(n) < 10_000 ? String.format("%,d", n) : gp(n);
	}

	/** Time spent: "--" up to a minute, then 47m, 8h 38m, and whole hours from a hundred. */
	public static String time(long ms)
	{
		if (ms <= 60_000L)
		{
			return "--";
		}
		return ms >= 100 * HOUR_MS ? (ms / HOUR_MS) + "h" : TaskTracker.formatDuration(ms);
	}

	/** "520/h", or "--" with no rate. */
	public static String rate(double perHour)
	{
		return perHour > 0 ? Math.round(perHour) + "/h" : "--";
	}

	/** "520/h, 39k xp/h, 133k gp/h". */
	public static String rates(double killsPerHour, double xpPerHour, double gpPerHour)
	{
		return rate(killsPerHour) + ", " + gp(Math.round(xpPerHour)) + " xp/h, " + gp(Math.round(gpPerHour)) + " gp/h";
	}

	/** "1,291 kills", "1 kill". */
	public static String kills(long n)
	{
		return count(n) + (n == 1 ? " kill" : " kills");
	}

	/** One row of a list: "1,291 kills, 4h 33m, 1.6m gp"; the time is left out when there is none. */
	public static String totals(long kills, long activeMs, long gp)
	{
		return kills(kills) + (activeMs > 60_000L ? ", " + time(activeMs) : "") + ", " + gp(gp) + " gp";
	}

	/** "3 tasks", "1 task". */
	public static String plural(long n, String one)
	{
		return n + " " + one + (n == 1 ? "" : "s");
	}

	// ---------------------------------------------------------------- the task

	/** The tooltip of the slaying badge: "Slaying: slayer helmet carried", "Dormant: not in a task area". */
	public static String modeWhy(String describe, boolean active)
	{
		String d = describe == null ? "" : describe;
		String reason = d.contains("(") && d.endsWith(")") ? d.substring(d.indexOf('(') + 1, d.length() - 1) : d.replace("Slaying mode: ", "");
		reason = reason.replace("helmet with you", "helmet carried");
		return (active ? "Slaying" : "Dormant") + (reason.isEmpty() ? "" : ": " + reason);
	}

	/**
	 * What the task still asks of the account, or null when nothing shows. The Slayer level is named
	 * only when the level is known and below it: a task in hand means the master saw the level.
	 * Other requirements cannot be checked from here, so they always show.
	 */
	public static String needs(Integer slayerLevel, int playerLevel, String other)
	{
		List<String> parts = new ArrayList<>();
		if (slayerLevel != null && slayerLevel > 1 && playerLevel >= 0 && playerLevel < slayerLevel)
		{
			parts.add(slayerLevel + " Slayer");
		}
		if (other != null && !other.trim().isEmpty())
		{
			parts.add(other.trim());
		}
		return parts.isEmpty() ? null : String.join(", ", parts);
	}

	/** The advice lines the history works out, as a label and a value; null for one this class does not know. */
	public static Line tip(String sentence)
	{
		if (sentence == null)
		{
			return null;
		}
		if (sentence.contains("bracelet of slaughter"))
		{
			return new Line("Wear", "Bracelet of slaughter", "Your xp/h on this task is well above your median: the bracelet makes it last longer.");
		}
		if (sentence.contains("bracelet of expeditious") || sentence.contains("expeditious bracelet"))
		{
			return new Line("Wear", "Expeditious bracelet", "Your xp/h on this task is well below your median: the bracelet ends it sooner.");
		}
		if (sentence.startsWith("Longer tasks"))
		{
			return new Line("Unlock", "Longer tasks", "Longer tasks of this monster are a Slayer reward you have not bought.");
		}
		return null;
	}

	/** An item the task wants that is not carried: "No Facemask". */
	public static String lacking(String items)
	{
		return "No " + items;
	}

	/** Why an item row is there: "Required: stops the stat drain. In your bank." */
	public static String lackingWhy(boolean required, String why, boolean inBank)
	{
		String s = (required ? "Required" : "Recommended") + (why == null || why.isEmpty() ? "" : ": " + why);
		return sentence(s) + (inBank ? " In your bank." : "");
	}

	/**
	 * A readiness warning in two or three words. Food, prayer restores and cannonballs are things to
	 * carry; the cannon lines are already statements and stay as they are.
	 */
	public static String problem(String label, String cannonballs)
	{
		if (label == null)
		{
			return "";
		}
		if (label.equals("Food"))
		{
			return "No food";
		}
		if (label.startsWith("Prayer"))
		{
			return "No prayer restores";
		}
		if (label.equals(cannonballs))
		{
			return "No " + lowerFirst(label);
		}
		if (label.equals("Dwarf Cannon quest"))
		{
			return "Dwarf Cannon not finished";
		}
		return label;
	}

	/** The supplies headline: "Prayer short by 26 kills". */
	public static String shortBy(String resource, long kills)
	{
		return cap(resource) + " short by " + plural(kills, "kill");
	}

	// ---------------------------------------------------------------- spots

	/**
	 * What a spot has, in the order it is read. What it lacks is left out: no "no cannon", no "single".
	 * A cannon the monsters are immune to is said once, so a cannon filter still explains itself.
	 */
	public static List<String> spotHas(Boolean cannon, boolean monstersImmune, Boolean multi, Boolean safespot, int spawns)
	{
		List<String> out = new ArrayList<>();
		if (Boolean.TRUE.equals(cannon))
		{
			out.add(monstersImmune ? "cannon (immune)" : "cannon");
		}
		if (Boolean.TRUE.equals(multi))
		{
			out.add("multi");
		}
		if (Boolean.TRUE.equals(safespot))
		{
			out.add("safespot");
		}
		if (spawns > 0)
		{
			out.add(plural(spawns, "spawn"));
		}
		return out;
	}

	/**
	 * What a spot holds, when that is more than a number of the task's own monster: "20 Basilisk Knights"
	 * on a Basilisks task, "5 Adults, 3 Babies", "18 warped". Null for "8 Basilisks" or "8 regular",
	 * which the count of spawns already says.
	 */
	public static String spotHolds(String amount, String taskName)
	{
		if (amount == null || taskName == null)
		{
			return null;
		}
		String all = amount.trim();
		if (all.isEmpty())
		{
			return null;
		}
		if (all.indexOf(',') >= 0)
		{
			// several kinds, or several floors: each with its own number
			return all;
		}
		String kind = all.replaceFirst("^[0-9~+\\- ]+", "").trim();
		String k = singular(kind);
		String task = singular(taskName);
		if (k.isEmpty() || k.equals("regular") || k.equals(task) || task.startsWith(k + " ") || task.endsWith(" " + k))
		{
			return null;
		}
		return all;
	}

	private static String singular(String s)
	{
		String t = s.toLowerCase(java.util.Locale.ROOT).trim();
		return t.endsWith("s") ? t.substring(0, t.length() - 1) : t;
	}

	/** How to get to a spot and how long: "Xeric's talisman, 27s", "10m on foot", "On foot". The time is null when unknown. */
	public static String travel(String via, String time)
	{
		if (via != null && !via.isEmpty())
		{
			return via + (time == null ? "" : ", " + time);
		}
		return time == null ? "On foot" : time + " on foot";
	}

	/** Your own rates at a spot as the scorer words them, shortened: "520/h, 133k gp/h, yours". */
	public static String ownRate(String scored)
	{
		if (scored == null)
		{
			return null;
		}
		Matcher m = OWN_RATE.matcher(scored);
		return m.matches() ? m.group(1) + "/h, " + m.group(2) + " gp/h, yours" : tidy(scored);
	}

	/** Every unmet requirement among a spot's reasons on one line: "Needs 62 Agility (have 58), Lost City"; null when there is none. */
	public static String needs(List<String> reasons)
	{
		List<String> parts = new ArrayList<>();
		if (reasons != null)
		{
			for (String r : reasons)
			{
				if (r != null && r.startsWith("needs "))
				{
					parts.add(tidy(r.substring("needs ".length())));
				}
			}
		}
		return parts.isEmpty() ? null : "Needs " + String.join(", ", parts);
	}

	// ---------------------------------------------------------------- the way there

	/** "1.2k tiles north-west"; the direction is left out when unknown. */
	public static String distance(int tiles, String compass)
	{
		String dir = compassWord(compass);
		return gp(tiles) + (tiles == 1 ? " tile" : " tiles") + (dir.isEmpty() ? "" : " " + dir);
	}

	public static String compassWord(String c)
	{
		switch (c == null ? "" : c)
		{
			case "N": return "north";
			case "NE": return "north-east";
			case "E": return "east";
			case "SE": return "south-east";
			case "S": return "south";
			case "SW": return "south-west";
			case "W": return "west";
			case "NW": return "north-west";
			default: return "";
		}
	}

	/**
	 * The next step as the advisor words it. Between tasks it repeats the leg it is on, which the
	 * card already shows above it, so that is taken off the front.
	 */
	public static String step(String step, String leg)
	{
		String s = step == null ? "" : step.trim();
		if (leg != null && !leg.isEmpty())
		{
			if (s.equals(leg))
			{
				return "";
			}
			if (s.startsWith(leg + ". "))
			{
				s = s.substring(leg.length() + 2);
			}
		}
		return tidy(s);
	}

	/**
	 * A way's state in a word or two. A state that only repeats the way's own name (a fairy ring
	 * that is "fairy rings") says nothing and is left out.
	 */
	public static String wayStatus(String label, String status)
	{
		if (status == null)
		{
			return "";
		}
		if (status.startsWith("seen in your bank"))
		{
			return "in bank";
		}
		if (status.contains("no quick way"))
		{
			return "no quick way home";
		}
		if (status.equals("in your house"))
		{
			return "in house";
		}
		if (status.equals("not in your house"))
		{
			return "not in house";
		}
		if (status.startsWith("fairy rings locked"))
		{
			return "locked";
		}
		if (status.startsWith("needs the "))
		{
			return status.substring("needs the ".length());
		}
		if (status.startsWith("needs "))
		{
			return YOU_HAVE.matcher(status).replaceAll("").trim();
		}
		String l = label == null ? "" : label.toLowerCase();
		if ((status.equals("fairy rings") && l.contains("fairy ring")) || (status.equals("spirit tree") && l.contains("spirit tree")))
		{
			return "";
		}
		return status;
	}

	/** The tooltip of a way: how far it lands from the spot, then its state in full. */
	public static String wayWhy(int hops, String status)
	{
		String lands = hops <= 1 ? "Lands you there." : hops == 2 ? "A short run from where it lands." : "A long run from where it lands.";
		if (status == null || status.isEmpty())
		{
			return lands;
		}
		String s = status.contains("no quick way") ? "In your house, with no quick way home" : tidy(status);
		return lands + " " + sentence(s);
	}

	// ---------------------------------------------------------------- loot

	/** The tooltip of a dry odds row: "1/128. Never dropped in 702 kills." or "1/128. Dropped 2, the last 120 kills ago." */
	public static String dryWhy(String rarity, long seen, long killsSince)
	{
		String rate = rarity == null || rarity.isEmpty() ? "" : rarity + ". ";
		return rate + (seen > 0 ? "Dropped " + seen + ", the last " + plural(killsSince, "kill") + " ago." : "Never dropped in " + plural(killsSince, "kill") + ".");
	}

	/** The rest of a task's history, for the tooltip of its row: points, skips, best run, cannon, superiors. Null when there is none. */
	public static String historyWhy(TaskStats t)
	{
		List<String> parts = new ArrayList<>();
		if (t.getPointSamples() > 0)
		{
			parts.add("+" + Math.round(t.avgPoints()) + " points a task (" + t.getPointSamples() + " recorded)");
		}
		if (t.getSkips() > 0 || t.getBlocks() > 0)
		{
			parts.add("Skipped " + t.getSkips() + "x" + (t.getBlocks() > 0 ? ", blocked" : "") + ", " + t.getPointsSpent() + " points");
		}
		if (t.getBestKph() > 0)
		{
			parts.add("Best run " + rate(t.getBestKph()));
		}
		if (t.getCannonKph() > 0 && t.getPlainKph() > 0)
		{
			parts.add("Cannon " + rate(t.getCannonKph()) + ", " + rate(t.getPlainKph()) + " without");
		}
		if (t.getSuperiors() > 0)
		{
			parts.add(plural(t.getSuperiors(), "superior"));
		}
		return parts.isEmpty() ? null : String.join(". ", parts) + ".";
	}

	// ---------------------------------------------------------------- general

	/** Takes the filler out of a line worded elsewhere: "from here", "you own", "for you here", "it is". */
	public static String tidy(String s)
	{
		if (s == null)
		{
			return "";
		}
		String t = s.replace("; no teleport you own", "")
			.replace("no teleport you own", "no teleport")
			.replace(" for you here", "")
			.replace(" from here", "")
			.replace("(it is in your bank)", "(in your bank)");
		return YOU_HAVE.matcher(t).replaceAll("(have $1)").trim();
	}

	/** Capital first letter, full stop at the end. */
	public static String sentence(String s)
	{
		if (s == null || s.trim().isEmpty())
		{
			return "";
		}
		String t = cap(s.trim());
		char last = t.charAt(t.length() - 1);
		return last == '.' || last == '!' || last == '?' ? t : t + ".";
	}

	public static String cap(String s)
	{
		return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	public static String lowerFirst(String s)
	{
		return s == null || s.isEmpty() ? "" : Character.toLowerCase(s.charAt(0)) + s.substring(1);
	}

	/**
	 * A tooltip as Swing wants it: a short one as it is, a long one broken into lines of about
	 * fifty characters, because a plain tooltip is drawn on one line however long it is.
	 */
	public static String tooltip(String text)
	{
		if (text == null || text.isEmpty())
		{
			return null;
		}
		if (text.length() <= TOOLTIP_LINE || text.startsWith("<html>"))
		{
			return text;
		}
		StringBuilder sb = new StringBuilder("<html>");
		int line = 0;
		for (String word : text.split(" "))
		{
			if (line > 0 && line + 1 + word.length() > TOOLTIP_LINE)
			{
				sb.append("<br>");
				line = 0;
			}
			else if (line > 0)
			{
				sb.append(' ');
				line++;
			}
			sb.append(word.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"));
			line += word.length();
		}
		return sb.append("</html>").toString();
	}
}
