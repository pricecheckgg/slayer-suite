package com.slayersuite.history;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The drops that are marked on the floor whatever they are worth. A value filter hides an ancient shard or a piece
 * of the dark totem, since neither sells for much, and those are the drops people go to the Catacombs for. The list
 * is a setting: one name per comma, a star for any run of characters.
 */
public final class MarkedDrops
{
	public static final String DEFAULT = "Ancient shard, Dark totem*, Brimstone key, Larran's key, Clue scroll*, Scroll box*";

	private MarkedDrops()
	{
	}

	/** The setting split into its names: trimmed, lower case, empty ones dropped. */
	public static List<String> names(String setting)
	{
		List<String> out = new ArrayList<>();
		if (setting == null)
		{
			return out;
		}
		for (String part : setting.split(","))
		{
			String n = part.trim().toLowerCase(Locale.ROOT);
			if (!n.isEmpty())
			{
				out.add(n);
			}
		}
		return out;
	}

	/** Whether an item's name is on the list. */
	public static boolean listed(List<String> names, String itemName)
	{
		if (itemName == null || names == null)
		{
			return false;
		}
		String n = itemName.trim().toLowerCase(Locale.ROOT);
		for (String want : names)
		{
			if (matches(want, n))
			{
				return true;
			}
		}
		return false;
	}

	/** A name against one entry of the list, both lower case. Each star in the entry stands for any run of characters. */
	static boolean matches(String entry, String name)
	{
		if (entry.indexOf('*') < 0)
		{
			return entry.equals(name);
		}
		String[] parts = entry.split("\\*", -1);
		if (!name.startsWith(parts[0]))
		{
			return false;
		}
		int at = parts[0].length();
		for (int i = 1; i < parts.length - 1; i++)
		{
			int found = name.indexOf(parts[i], at);
			if (found < 0)
			{
				return false;
			}
			at = found + parts[i].length();
		}
		String last = parts[parts.length - 1];
		return name.length() - at >= last.length() && name.endsWith(last);
	}

	/** Remembers, item by item, whether the list names it; starts over when the setting changes. Client thread. */
	public static final class Memo
	{
		private String setting;
		private List<String> names = java.util.Collections.emptyList();
		private final java.util.Map<Integer, Boolean> byId = new java.util.HashMap<>();

		/** nameOf gives an item's name; it is asked once an item. */
		public boolean listed(String listSetting, int id, java.util.function.IntFunction<String> nameOf)
		{
			String now = listSetting == null ? "" : listSetting;
			if (!now.equals(setting))
			{
				setting = now;
				names = names(now);
				byId.clear();
			}
			if (names.isEmpty() || id < 0)
			{
				return false;
			}
			return byId.computeIfAbsent(id, k -> MarkedDrops.listed(names, nameOf.apply(k)));
		}
	}
}
