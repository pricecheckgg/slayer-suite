package com.slayersuite;

import com.slayersuite.task.LoginWatch;
import net.runelite.api.GameState;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LoginWatchTest
{
	/** Feeds the states in order and returns, per state, whether it counted as an arrival. */
	private static String arrivals(LoginWatch watch, GameState... states)
	{
		StringBuilder out = new StringBuilder();
		for (GameState state : states)
		{
			out.append(watch.arrived(state) ? 'A' : '.');
		}
		return out.toString();
	}

	@Test
	public void aLoginArrivesOnceAndItsFirstSceneLoadDoesNot()
	{
		LoginWatch watch = new LoginWatch();
		assertEquals("..A.....", arrivals(watch, GameState.LOGIN_SCREEN, GameState.LOGGING_IN, GameState.LOGGED_IN,
			GameState.LOADING, GameState.LOGGED_IN, GameState.LOADING, GameState.LOADING, GameState.LOGGED_IN));
	}

	@Test
	public void everySceneLoadAfterwardsIsNotAnArrival()
	{
		LoginWatch watch = new LoginWatch();
		watch.arrived(GameState.LOGGING_IN);
		assertTrue(watch.arrived(GameState.LOGGED_IN));
		for (int i = 0; i < 50; i++)
		{
			assertFalse(watch.arrived(GameState.LOADING));
			assertFalse("scene load " + i, watch.arrived(GameState.LOGGED_IN));
		}
	}

	@Test
	public void aWorldHopArrives()
	{
		LoginWatch watch = new LoginWatch();
		arrivals(watch, GameState.LOGGING_IN, GameState.LOGGED_IN, GameState.LOADING, GameState.LOGGED_IN);
		assertEquals(".A..", arrivals(watch, GameState.HOPPING, GameState.LOGGED_IN, GameState.LOADING, GameState.LOGGED_IN));
	}

	@Test
	public void aLoginIsStillSeenWhenTheSceneLoadsBeforeLoggedIn()
	{
		LoginWatch watch = new LoginWatch();
		arrivals(watch, GameState.LOGGING_IN, GameState.LOGGED_IN);
		assertEquals("...A", arrivals(watch, GameState.LOGIN_SCREEN, GameState.LOGGING_IN, GameState.LOADING, GameState.LOGGED_IN));
		assertEquals("..A", arrivals(watch, GameState.HOPPING, GameState.LOADING, GameState.LOGGED_IN));
	}

	@Test
	public void aLogoutAndLoginArrivesAgain()
	{
		LoginWatch watch = new LoginWatch();
		assertEquals(".A", arrivals(watch, GameState.LOGGING_IN, GameState.LOGGED_IN));
		assertEquals("..A", arrivals(watch, GameState.LOGIN_SCREEN, GameState.LOGGING_IN, GameState.LOGGED_IN));
		assertEquals("...A", arrivals(watch, GameState.LOGIN_SCREEN, GameState.LOGIN_SCREEN_AUTHENTICATOR, GameState.LOGGING_IN, GameState.LOGGED_IN));
	}

	@Test
	public void aLostConnectionThatComesBackArrives()
	{
		LoginWatch watch = new LoginWatch();
		arrivals(watch, GameState.LOGGING_IN, GameState.LOGGED_IN);
		assertEquals(".A", arrivals(watch, GameState.CONNECTION_LOST, GameState.LOGGED_IN));
	}

	@Test
	public void theFirstLoggedInSeenCountsBecauseWhatCameBeforeIsUnknown()
	{
		// the plugin was turned on while playing: the first thing it hears is the end of a scene load
		LoginWatch watch = new LoginWatch();
		assertEquals(".A..", arrivals(watch, GameState.LOADING, GameState.LOGGED_IN, GameState.LOADING, GameState.LOGGED_IN));

		watch.reset();
		assertEquals(".A", arrivals(watch, GameState.LOADING, GameState.LOGGED_IN));
	}

	@Test
	public void awayIsEveryStateButPlayingAndLoading()
	{
		for (GameState state : GameState.values())
		{
			boolean inGame = state == GameState.LOGGED_IN || state == GameState.LOADING;
			assertEquals(state.name(), !inGame, LoginWatch.away(state));
		}
	}
}
