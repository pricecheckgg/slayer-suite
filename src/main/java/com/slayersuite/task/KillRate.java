package com.slayersuite.task;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Kills per hour while slaying, counted from when you started fighting.
 *
 * The time runs from the first contact with a task monster, so the first kill already gives a
 * rate: one kill after twenty seconds of fighting is 180 an hour. Counted between kills alone,
 * two kills two seconds apart read as 1,800 an hour, and every task began with whatever its
 * first two kills happened to say. Kills that land together all count.
 *
 * A stretch ends after four minutes with neither a kill nor a fight, and the next one starts
 * from nothing. Of a long stretch only the last fifteen minutes count.
 *
 * Early in a stretch the rate leans on your usual rate for the task, when there is one: wholly
 * at the start, less with every minute, and not at all after ten minutes. Without a usual rate
 * there is none to show until the stretch has a fair sample.
 */
public final class KillRate
{
	static final long WINDOW_MS = 15 * 60_000L;
	static final long BREAK_GAP_MS = 4 * 60_000L;
	/** A fair sample: three kills over a minute, or one over three minutes. */
	static final int FAIR_KILLS = 3;
	static final long FAIR_MS = 60_000L;
	static final long FAIR_SLOW_MS = 3 * 60_000L;
	/** The usual rate counts as this much slaying already done, or this many kills of it, whichever is longer. */
	static final long USUAL_MS = 3 * 60_000L;
	static final int USUAL_KILLS = 3;
	/** It has faded out after this long, or this many kills at the usual rate, whichever is longer. */
	static final long FADE_MS = 10 * 60_000L;
	static final int FADE_KILLS = 10;

	/** Each entry: when, and how many kills were counted then. */
	private final Deque<long[]> kills = new ArrayDeque<>();
	/** When this stretch began; 0 for none. */
	private long start;
	/** The stretch began with a fight that was seen, not with a kill out of nowhere. */
	private boolean startSeen;
	private long lastActive;
	/** The last stretch's rate an hour, once it had a fair sample: the usual rate of a task with no history yet. */
	private double carried;

	/** You are fighting a task monster, or one is fighting you. */
	public synchronized void contact(long now)
	{
		open(now, true);
		lastActive = now;
	}

	/** Kills counted now. */
	public synchronized void kills(long now, int count)
	{
		if (count <= 0)
		{
			return;
		}
		open(now, false);
		kills.addLast(new long[]{now, count});
		lastActive = now;
		while (!kills.isEmpty() && now - kills.peekFirst()[0] > WINDOW_MS)
		{
			kills.pollFirst();
		}
	}

	private void open(long now, boolean fight)
	{
		if (start != 0 && now - lastActive <= BREAK_GAP_MS)
		{
			return;
		}
		close();
		start = now;
		startSeen = fight;
	}

	private void close()
	{
		if (start != 0)
		{
			// as it stood when you stopped, not after the idle minutes that followed
			double was = live(lastActive);
			if (was > 0)
			{
				carried = was;
			}
		}
		kills.clear();
		start = 0;
		startSeen = false;
		lastActive = 0;
	}

	/** A hop or a logout ends the stretch; how it went is remembered for the next one. */
	public synchronized void pause()
	{
		close();
	}

	/** Another task, or a new assignment: nothing is kept. */
	public synchronized void reset()
	{
		close();
		carried = 0;
	}

	/** Kills and the milliseconds they took, for the stretch so far or its last fifteen minutes; null with no stretch. */
	private double[] sample(long now)
	{
		if (start == 0)
		{
			return null;
		}
		long until = Math.max(start, Math.min(now, lastActive + BREAK_GAP_MS));
		long from = start;
		boolean windowed = until - from > WINDOW_MS;
		if (windowed)
		{
			from = until - WINDOW_MS;
		}
		long count = 0;
		for (long[] k : kills)
		{
			// a stretch that began with a kill has no time before it to count that kill against
			if (k[0] > from || (startSeen && !windowed))
			{
				count += k[1];
			}
		}
		return new double[]{count, until - from};
	}

	static boolean fair(double kills, double ms)
	{
		return (kills >= FAIR_KILLS && ms >= FAIR_MS) || (kills >= 1 && ms >= FAIR_SLOW_MS);
	}

	/** Your own rate an hour in this stretch; 0 until it has a fair sample. */
	public synchronized double live(long now)
	{
		double[] s = sample(now);
		return s != null && fair(s[0], s[1]) ? s[0] * 3_600_000.0 / s[1] : 0;
	}

	/**
	 * The rate an hour to show and to plan with: yours, leaning on the usual rate early in a
	 * stretch. usualPerHour is the rate from your history, 0 when there is none; the stretch
	 * before this one stands in then. 0 when there is nothing to go by.
	 */
	public synchronized double shown(long now, double usualPerHour)
	{
		double usual = usualPerHour > 0 ? usualPerHour : carried;
		double[] s = sample(now);
		if (usual <= 0)
		{
			return s != null && fair(s[0], s[1]) ? s[0] * 3_600_000.0 / s[1] : 0;
		}
		if (s == null)
		{
			return usual;
		}
		double perMs = usual / 3_600_000.0;
		double base = Math.max(USUAL_MS, USUAL_KILLS / perMs);
		double fade = Math.max(FADE_MS, FADE_KILLS / perMs);
		double lean = base * Math.max(0, 1 - s[1] / fade);
		return (s[0] + perMs * lean) / (s[1] + lean) * 3_600_000.0;
	}
}
