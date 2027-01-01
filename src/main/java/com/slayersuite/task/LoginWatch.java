package com.slayersuite.task;

import net.runelite.api.GameState;

/**
 * Tells an arrival in the game from a scene load. The client reports LOGGED_IN after both. After a
 * login, a world hop or a lost connection the game sends the account's values again. After LOADING
 * (walking on, a teleport, a dungeon entrance) nothing was reset and nothing is sent again.
 */
public final class LoginWatch
{
	/** Out of the game since the last LOGGED_IN. True at the start: what came before is not known. */
	private boolean away = true;

	/** True for every state in which you are out of the game; false while playing and during a scene load. */
	public static boolean away(GameState state)
	{
		return state != GameState.LOGGED_IN && state != GameState.LOADING;
	}

	/**
	 * Takes every game state in the order the client reports them. True when this LOGGED_IN ends a
	 * login, a hop or a reconnect, and for the first one seen; false when only a scene load came before it.
	 */
	public boolean arrived(GameState state)
	{
		if (state == GameState.LOGGED_IN)
		{
			boolean was = away;
			away = false;
			return was;
		}
		if (away(state))
		{
			away = true;
		}
		return false;
	}

	/** The next LOGGED_IN counts as an arrival again. */
	public void reset()
	{
		away = true;
	}
}
