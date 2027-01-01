package com.slayersuite.readiness;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Says whether an item is among a set of normalised item names without walking the set. An item is there when a name
 * equals it, or starts with it followed by a space or an opening bracket ("slayer ring (eternal)" for "slayer ring")
 * and is not a dead variant of it ("xeric's talisman (inert)"). Built once from the names; build a new one when they
 * change.
 */
final class ItemIndex
{
	/** The endings that make a variant dead for {@link #owns}. */
	private static final Pattern DEAD_SUFFIX = Pattern.compile("\\((inert|uncharged|empty|broken|0)\\)");

	/** The names themselves, as handed in: an index is thrown away when they change. */
	private final Set<String> names;
	/** Every start of a live variant that ends before a space or an opening bracket. */
	private final Set<String> stems = new HashSet<>();
	/** The same for variants that only {@link #holds} counts as live: broken ones. */
	private final Set<String> brokenStems = new HashSet<>();

	ItemIndex(Set<String> names)
	{
		this.names = names;
		for (String have : names)
		{
			int cut = nextBreak(have, 0);
			if (cut < 0)
			{
				// one word: only its own name finds it
				continue;
			}
			// only a name with a bracket can be a dead variant
			boolean bracket = have.indexOf('(') >= 0;
			if (bracket && (have.contains("(inert)") || have.contains("(uncharged)") || have.contains("(empty)")))
			{
				// dead by either rule
				continue;
			}
			Set<String> into = bracket && DEAD_SUFFIX.matcher(have).find() ? brokenStems : stems;
			for (; cut >= 0; cut = nextBreak(have, cut + 1))
			{
				into.add(have.substring(0, cut));
			}
		}
	}

	private static int nextBreak(String name, int from)
	{
		for (int i = from; i < name.length(); i++)
		{
			char c = name.charAt(i);
			if (c == ' ' || c == '(')
			{
				return i;
			}
		}
		return -1;
	}

	/** The item or a live variant of it is among the names; inert, uncharged, empty and broken variants are not live. */
	boolean owns(String want)
	{
		return names.contains(want) || stems.contains(want);
	}

	/** As {@link #owns}, but a broken variant counts: the rule for what is carried and what lies in the bank. */
	boolean holds(String want)
	{
		return names.contains(want) || stems.contains(want) || brokenStems.contains(want);
	}
}
