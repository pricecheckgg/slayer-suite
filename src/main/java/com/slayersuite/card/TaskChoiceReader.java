package com.slayersuite.card;

import com.slayersuite.task.TaskModifier;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Value;

/**
 * Reads Mortimer's task choice screen from its texts. The rows under CONTENT are built by a client
 * script, so nothing about their order is assumed: a text is a name when the dataset knows it, an
 * amount when it reads "Amount: 200 to 250", a bonus when TaskModifier can parse it. Each amount or
 * bonus belongs to the option whose background holds it, or failing a background, to the nearest
 * name along the axis the options are stacked on. Pure, so it is tested without a client.
 */
public final class TaskChoiceReader
{
	/** More names than Mortimer ever offers means the screen is not what this reader expects. */
	public static final int MAX_OPTIONS = 4;
	/** A task name is short; anything longer is a sentence from the screen. */
	private static final int MAX_NAME = 40;
	private static final Pattern AMOUNT = Pattern.compile("(?i)^amount:?\\s*(\\d[\\d,]*)(?:\\s*(?:to|-|–)\\s*(\\d[\\d,]*))?$");

	/** One text widget: its index among its parent's children, what it says and where it is drawn. */
	@Value
	public static class Line
	{
		int index;
		String text;
		Rectangle bounds;
	}

	private TaskChoiceReader()
	{
	}

	/** Tags, line breaks and runs of spaces removed. */
	public static String clean(String text)
	{
		if (text == null)
		{
			return "";
		}
		return text.replaceAll("<br\\s*/?>", " ").replaceAll("<[^>]*>", "").replace(' ', ' ').replaceAll("\\s+", " ").trim();
	}

	/** "Amount: 200 to 250" as {200, 250}; a single number twice; null for anything else. */
	public static int[] amount(String text)
	{
		Matcher m = AMOUNT.matcher(clean(text));
		if (!m.matches())
		{
			return null;
		}
		try
		{
			int lo = Integer.parseInt(m.group(1).replace(",", ""));
			int hi = m.group(2) == null ? lo : Integer.parseInt(m.group(2).replace(",", ""));
			return new int[]{Math.min(lo, hi), Math.max(lo, hi)};
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/**
	 * The options on screen in screen order (top to bottom, then left to right). boxes are the
	 * non-text widgets' bounds (backgrounds, buttons); keyOf turns a cleaned text into a dataset
	 * key, or null when it is not a task name. Empty when nothing reads as a task or the screen
	 * holds more names than Mortimer offers.
	 */
	public static List<TaskChoiceOption> read(List<Line> lines, List<Rectangle> boxes, Function<String, String> keyOf)
	{
		List<Line> names = new ArrayList<>();
		List<String> keys = new ArrayList<>();
		List<Line> amounts = new ArrayList<>();
		List<Line> pills = new ArrayList<>();
		for (Line raw : lines)
		{
			if (raw == null || raw.bounds == null)
			{
				continue;
			}
			String text = clean(raw.text);
			if (text.isEmpty())
			{
				continue;
			}
			Line l = new Line(raw.index, text, raw.bounds);
			if (AMOUNT.matcher(text).matches())
			{
				amounts.add(l);
				continue;
			}
			if (TaskModifier.parse(text) != null)
			{
				pills.add(l);
				continue;
			}
			if (text.length() > MAX_NAME)
			{
				continue;
			}
			String key = keyOf.apply(text);
			if (key != null && !key.isEmpty())
			{
				names.add(l);
				keys.add(key);
			}
		}
		int n = names.size();
		if (n == 0 || n > MAX_OPTIONS)
		{
			return new ArrayList<>();
		}
		// the background of each option: the largest box holding that name and no other
		Rectangle[] rows = new Rectangle[n];
		if (boxes != null)
		{
			for (Rectangle box : boxes)
			{
				if (box == null || box.isEmpty())
				{
					continue;
				}
				int holds = -1;
				for (int i = 0; i < n; i++)
				{
					if (box.contains(centre(names.get(i).bounds)))
					{
						holds = holds == -1 ? i : -2;
					}
				}
				if (holds >= 0 && (rows[holds] == null || area(box) > area(rows[holds])))
				{
					rows[holds] = box;
				}
			}
		}
		boolean stackedDown = stackedDown(names);
		int[] min = new int[n];
		int[] max = new int[n];
		TaskModifier[] mods = new TaskModifier[n];
		Rectangle[] union = new Rectangle[n];
		Arrays.fill(mods, TaskModifier.NONE);
		for (int i = 0; i < n; i++)
		{
			union[i] = new Rectangle(names.get(i).bounds);
		}
		for (Line a : amounts)
		{
			int i = owner(a, names, rows, stackedDown);
			if (max[i] == 0)
			{
				int[] range = amount(a.text);
				if (range != null)
				{
					min[i] = range[0];
					max[i] = range[1];
				}
			}
			union[i].add(a.bounds);
		}
		for (Line p : pills)
		{
			int i = owner(p, names, rows, stackedDown);
			if (!mods[i].present())
			{
				mods[i] = TaskModifier.parse(p.text);
			}
			union[i].add(p.bounds);
		}
		Integer[] order = new Integer[n];
		for (int i = 0; i < n; i++)
		{
			order[i] = i;
		}
		Arrays.sort(order, Comparator.<Integer>comparingInt(i -> names.get(i).bounds.y).thenComparingInt(i -> names.get(i).bounds.x));
		List<TaskChoiceOption> out = new ArrayList<>();
		for (int i : order)
		{
			Rectangle b = rows[i] != null ? new Rectangle(rows[i]) : union[i];
			out.add(new TaskChoiceOption(names.get(i).text, keys.get(i), min[i], max[i], mods[i], b));
		}
		return out;
	}

	/** True when the names sit under one another (rows) rather than beside one another (columns). */
	static boolean stackedDown(List<Line> names)
	{
		int minX = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int minY = Integer.MAX_VALUE;
		int maxY = Integer.MIN_VALUE;
		for (Line l : names)
		{
			minX = Math.min(minX, l.bounds.x);
			maxX = Math.max(maxX, l.bounds.x);
			minY = Math.min(minY, l.bounds.y);
			maxY = Math.max(maxY, l.bounds.y);
		}
		return maxY - minY >= maxX - minX;
	}

	/**
	 * The option a line belongs to: the one whose background holds its centre; failing a background,
	 * for rows the band from a name's top (with a text height of slack above it) down to the next
	 * name's, for columns the nearest name across.
	 */
	private static int owner(Line l, List<Line> names, Rectangle[] rows, boolean stackedDown)
	{
		java.awt.Point c = centre(l.bounds);
		for (int i = 0; i < rows.length; i++)
		{
			if (rows[i] != null && rows[i].contains(c))
			{
				return i;
			}
		}
		int best = 0;
		if (stackedDown)
		{
			// the name whose band starts highest while still above the line's centre
			int bestTop = Integer.MIN_VALUE;
			boolean found = false;
			int firstTop = Integer.MAX_VALUE;
			for (int i = 0; i < names.size(); i++)
			{
				Rectangle nb = names.get(i).bounds;
				int top = nb.y - nb.height;
				if (top < firstTop)
				{
					firstTop = top;
					if (!found)
					{
						best = i;
					}
				}
				if (top <= c.y && top > bestTop)
				{
					bestTop = top;
					best = i;
					found = true;
				}
			}
			return best;
		}
		double bestD = Double.MAX_VALUE;
		for (int i = 0; i < names.size(); i++)
		{
			double d = Math.abs(centre(names.get(i).bounds).x - c.x);
			if (d < bestD)
			{
				bestD = d;
				best = i;
			}
		}
		return best;
	}

	private static java.awt.Point centre(Rectangle r)
	{
		return new java.awt.Point(r.x + r.width / 2, r.y + r.height / 2);
	}

	private static long area(Rectangle r)
	{
		return (long) r.width * r.height;
	}
}
