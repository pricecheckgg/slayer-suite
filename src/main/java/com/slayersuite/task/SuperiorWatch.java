package com.slayersuite.task;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

/**
 * Tells your superior from somebody else's. A superior standing nearby says nothing about whose
 * it is: in a shared spot most of them are another player's. The game's chat line, "A superior
 * foe has appeared...", goes only to the player whose kill brought it, within a tick of the
 * spawn. So a superior is yours when that line and its spawn come within a few seconds of each
 * other, whichever is seen first; with several to choose from, the one nearest you.
 *
 * T is the monster as the client hands it over.
 */
final class SuperiorWatch<T>
{
	/** The line and the spawn belong together within this long. */
	static final long MATCH_MS = 5_000L;

	private static final class Seen<T>
	{
		final T npc;
		final long at;
		final int distance;

		Seen(T npc, long at, int distance)
		{
			this.npc = npc;
			this.at = at;
			this.distance = distance;
		}
	}

	private final Deque<Seen<T>> unclaimed = new ArrayDeque<>();
	/** When the game said a superior of yours appeared and none had been seen to go with it; 0 otherwise. */
	private long waitingSince;

	/**
	 * A superior appeared, this many tiles from you. True when it is yours: the game said so a
	 * moment ago. Otherwise it is kept in case the game says so in a moment.
	 */
	boolean spawned(T npc, long now, int distance)
	{
		prune(now);
		if (waitingSince > 0 && now - waitingSince <= MATCH_MS)
		{
			waitingSince = 0;
			return true;
		}
		waitingSince = 0;
		unclaimed.addLast(new Seen<>(npc, now, distance));
		return false;
	}

	/**
	 * The game said a superior of yours appeared. Returns it when it has been seen already, the
	 * nearest of those that just spawned; null when it has not, and the next spawn is taken.
	 */
	T said(long now)
	{
		prune(now);
		Seen<T> mine = null;
		for (Seen<T> s : unclaimed)
		{
			if (mine == null || s.distance < mine.distance)
			{
				mine = s;
			}
		}
		if (mine == null)
		{
			waitingSince = now;
			return null;
		}
		unclaimed.remove(mine);
		waitingSince = 0;
		return mine.npc;
	}

	/** A superior left or died. */
	void gone(T npc)
	{
		for (Iterator<Seen<T>> it = unclaimed.iterator(); it.hasNext();)
		{
			if (it.next().npc == npc)
			{
				it.remove();
			}
		}
	}

	void clear()
	{
		unclaimed.clear();
		waitingSince = 0;
	}

	private void prune(long now)
	{
		while (!unclaimed.isEmpty() && now - unclaimed.peekFirst().at > MATCH_MS)
		{
			unclaimed.pollFirst();
		}
	}
}
