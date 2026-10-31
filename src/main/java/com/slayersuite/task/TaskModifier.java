package com.slayersuite.task;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Value;

/**
 * The bonus Mortimer puts on a task (he calls them mortifiers): points on completion, more or fewer
 * kills, a better clue rate, a better superior unique rate or more Slayer xp. Read from the game's
 * own modifier values, so it is known at login with no gem check; NONE on every other master's task.
 */
@Value
public class TaskModifier
{
	public enum Kind
	{
		NONE, POINTS, QUANTITY, CLUES, SUPERIOR_CHANCE, XP_BOOST, UNKNOWN
	}

	public static final TaskModifier NONE = new TaskModifier(Kind.NONE, 0);

	/** A bonus pill as the task choice screen words it: a sign, a number, an optional percent sign and the noun. */
	private static final Pattern PILL = Pattern.compile("^([+-])\\s*(\\d{1,5})\\s*(%?)\\s*([A-Za-z][A-Za-z ]*)$");

	Kind kind;
	/** Points, kills or percent; negative for a shorter task. */
	int value;

	/** A modifier of the given kind; NONE stays the one NONE. */
	public static TaskModifier of(Kind kind, int value, boolean negative)
	{
		if (kind == null || kind == Kind.NONE)
		{
			return NONE;
		}
		return new TaskModifier(kind, negative ? -Math.abs(value) : Math.abs(value));
	}

	/**
	 * The bonus read back from its pill on the task choice screen: "+265% Superior unique chance",
	 * "+75 Assigned", "-20 Assigned", "+40 Slayer Points", "+150% Clue chance", "+75% Slayer XP".
	 * Tags, colour codes and stray spaces are ignored and case does not matter. Null when the text
	 * is not a bonus at all (a task name, an amount line, a title); UNKNOWN when it has the shape
	 * of one but names something no build has seen.
	 */
	public static TaskModifier parse(String text)
	{
		if (text == null)
		{
			return null;
		}
		String t = text.replaceAll("<[^>]*>", " ").replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
		Matcher m = PILL.matcher(t);
		if (!m.matches())
		{
			return null;
		}
		boolean negative = "-".equals(m.group(1));
		int value;
		try
		{
			value = Integer.parseInt(m.group(2));
		}
		catch (NumberFormatException e)
		{
			return null;
		}
		String noun = m.group(4).trim().toLowerCase(Locale.ROOT);
		Kind kind;
		if (noun.contains("assigned"))
		{
			kind = Kind.QUANTITY;
		}
		else if (noun.contains("point"))
		{
			kind = Kind.POINTS;
		}
		else if (noun.contains("clue"))
		{
			kind = Kind.CLUES;
		}
		else if (noun.contains("superior"))
		{
			kind = Kind.SUPERIOR_CHANCE;
		}
		else if (noun.contains("xp") || noun.contains("experience"))
		{
			kind = Kind.XP_BOOST;
		}
		else
		{
			kind = Kind.UNKNOWN;
		}
		return of(kind, value, negative);
	}

	/** The game's modifier ids in the order of its table: 0 none, 1 points, 2 quantity, 3 clues, 4 superior chance, 5 xp. */
	public static Kind kindOf(int id)
	{
		switch (id)
		{
			case 0: return Kind.NONE;
			case 1: return Kind.POINTS;
			case 2: return Kind.QUANTITY;
			case 3: return Kind.CLUES;
			case 4: return Kind.SUPERIOR_CHANCE;
			case 5: return Kind.XP_BOOST;
			default: return Kind.UNKNOWN;
		}
	}

	public boolean present()
	{
		return kind != Kind.NONE;
	}

	/** Clue, superior and xp bonuses are percentages; points and kills are counts. */
	public boolean percent()
	{
		return kind == Kind.CLUES || kind == Kind.SUPERIOR_CHANCE || kind == Kind.XP_BOOST;
	}

	/** 3.65 for +265%; 1 for anything that is not a percentage. */
	public double factor()
	{
		return percent() ? 1 + value / 100.0 : 1;
	}

	/** As the game words it on the task choice screen: "+265% Superior unique chance", "+75 Assigned", "-20 Assigned", "+40 Slayer Points". */
	public String label()
	{
		if (kind == Kind.NONE)
		{
			return "";
		}
		return (value < 0 ? "-" : "+") + Math.abs(value) + (percent() ? "%" : "") + " " + noun();
	}

	/** What the number is of. */
	public String noun()
	{
		switch (kind)
		{
			case POINTS: return "Slayer Points";
			case QUANTITY: return "Assigned";
			case CLUES: return "Clue chance";
			case SUPERIOR_CHANCE: return "Superior unique chance";
			case XP_BOOST: return "Slayer XP";
			case UNKNOWN: return "bonus";
			default: return "";
		}
	}
}
