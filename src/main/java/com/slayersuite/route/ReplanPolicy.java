package com.slayersuite.route;

/**
 * When the route may be searched again. A search can flood a large part of the map, so it is
 * worth running only when its answer can change and somebody will see it: at once for a new pin
 * or a teleport, quickly while you close in on the spot your own way, with a growing gap while
 * you wander or walk in circles, once a minute while the plugin is not guiding you, and hardly at
 * all after a search that found no way. Pure bookkeeping, so it can be tested without a client.
 */
final class ReplanPolicy
{
	/** What asks for the search. */
	enum Why
	{
		/** A new pin, a login, or something else that makes every earlier answer stale. */
		TARGET,
		/** Guiding has just come back on and you are not on the route it left behind. */
		WAKE,
		/** You teleported, rode or climbed somewhere the route did not expect. */
		JUMP,
		/** There is a pin and no plan for it. */
		MISSING,
		/** You walked off the route. */
		DRIFT
	}

	static final long MIN_GAP_MS = 1_200L;
	static final long JUMP_GAP_MS = 600L;
	/** Walking off the route again and again without getting nearer doubles the wait up to this. */
	static final long MAX_DRIFT_GAP_MS = 30_000L;
	/** While nothing is drawn (you are skilling or bossing with a task) the plan is only kept roughly current. */
	static final long QUIET_GAP_MS = 60_000L;
	/** A search that found no way is not repeated from about the same place sooner than this. */
	static final long NO_WAY_GAP_MS = 5 * 60_000L;
	static final int NO_WAY_MOVE_TILES = 64;
	/** This much nearer the spot than you have been so far means you are heading there, route or not: two ticks of running. */
	static final int APPROACH_TILES = 4;
	/** This far along a route means you are following it; the first tiles are where any search starts. */
	static final int PROGRESS_TILES = 6;
	private static final int MAX_MISSES = 5;

	private boolean asked;
	private long lastRequestMs;
	/** The nearest you have been to the pin at any search since the pin, the last teleport, or guiding came back. */
	private int closest;
	private int misses;
	private long pausedUntilMs;
	private boolean noWay;
	private int noWayStart;
	private long noWayAtMs;

	/** A new pin: what was learned about the old one no longer applies. */
	synchronized void newTarget()
	{
		misses = 0;
		noWay = false;
	}

	/** Something that could open a way has changed (a transport learned, a level or quest gained): a failed search may be tried again. */
	synchronized void newInformation()
	{
		noWay = false;
	}

	/** You stand on the route at this index: far enough along it, the next step off it is answered quickly again. */
	synchronized void onRoute(int index)
	{
		if (index >= PROGRESS_TILES)
		{
			misses = 0;
		}
	}

	/** No searches at all until then (the client is out of memory). */
	synchronized void pauseUntil(long untilMs)
	{
		pausedUntilMs = untilMs;
	}

	/** How a search from the given tile ended. */
	synchronized void result(boolean reached, int start, long now)
	{
		noWay = !reached;
		noWayStart = start;
		noWayAtMs = now;
	}

	/** True while the last search for this pin found no way. */
	synchronized boolean noWay()
	{
		return noWay;
	}

	/** The wait before the next search for walking off the route without getting nearer. */
	synchronized long driftGap()
	{
		return Math.min(MAX_DRIFT_GAP_MS, MIN_GAP_MS << Math.min(misses, MAX_MISSES));
	}

	/**
	 * True when a search for this reason may start now; the request is then counted as made.
	 *
	 * @param guiding the route is being shown: slaying mode is on, or the loop between tasks
	 * @param searching a search is still running
	 * @param here your tile, packed
	 * @param toGoal tiles from you to the pin as the crow flies
	 */
	synchronized boolean take(Why why, long now, boolean guiding, boolean searching, int here, int toGoal)
	{
		if (now < pausedUntilMs)
		{
			return false;
		}
		// against the nearest so far, not the last search: a lap around the bank gets nearer on half its steps
		boolean approaching = asked && toGoal <= closest - APPROACH_TILES;
		if (why != Why.TARGET)
		{
			long since = asked ? now - lastRequestMs : Long.MAX_VALUE;
			if (noWay && Packed.plane(here) == Packed.plane(noWayStart) && Packed.chebyshev(here, noWayStart) <= NO_WAY_MOVE_TILES && now - noWayAtMs < NO_WAY_GAP_MS)
			{
				// the same flood from about the same place would end the same way
				return false;
			}
			if (!guiding)
			{
				if (searching || since < QUIET_GAP_MS)
				{
					return false;
				}
			}
			else if (why == Why.JUMP)
			{
				if (since < JUMP_GAP_MS)
				{
					return false;
				}
			}
			else if (searching || since < (why == Why.DRIFT && !approaching ? driftGap() : MIN_GAP_MS))
			{
				return false;
			}
		}
		closest = !asked || why == Why.TARGET || why == Why.JUMP || why == Why.WAKE ? toGoal : Math.min(closest, toGoal);
		asked = true;
		lastRequestMs = now;
		if (why == Why.DRIFT && guiding && !approaching)
		{
			misses = Math.min(misses + 1, MAX_MISSES);
		}
		else if (why != Why.MISSING)
		{
			misses = 0;
		}
		return true;
	}
}
