package com.slayersuite.advisor;

import com.slayersuite.readiness.ReadinessChecker;
import java.lang.reflect.Proxy;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** One ranking of a task's spots asks about the cannon and the way home once, however many spots and teleports there are. */
public class AccountPassTest
{
	/** Counts the questions and answers them all the same way. */
	private static final class Items extends ReadinessChecker
	{
		int asked;
		boolean owned = true;

		Items()
		{
			super(null, null, null, null, null, null, null, null, null, null);
		}

		@Override
		public boolean owns(String itemName)
		{
			asked++;
			return owned;
		}
	}

	/** A client at the login screen: no quest, spellbook or level can be read from it. */
	private static Client loggedOut()
	{
		return (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class}, (proxy, method, args) ->
		{
			if (method.getName().equals("getGameState"))
			{
				return GameState.LOGIN_SCREEN;
			}
			throw new UnsupportedOperationException(method.getName());
		});
	}

	@Test
	public void outsideAPassEveryQuestionLooksAgain()
	{
		Items items = new Items();
		AccountState account = new AccountState(loggedOut(), items, null);
		assertTrue(account.ownsCannon());
		assertTrue(account.ownsCannon());
		assertTrue(account.ownsCannon());
		// four parts to a cannon, asked for each time
		assertEquals(12, items.asked);
	}

	@Test
	public void insideAPassTheCannonAndTheWayHomeAreLookedUpOnce()
	{
		Items items = new Items();
		AccountState account = new AccountState(loggedOut(), items, null);
		account.beginPass();
		for (int i = 0; i < 50; i++)
		{
			assertTrue(account.ownsCannon());
			assertTrue(account.canTeleportHome());
		}
		account.endPass();
		// the four cannon parts, and the house tablet that settles the way home
		assertEquals(5, items.asked);
	}

	@Test
	public void theAnswerHoldsForThePassAndNoLonger()
	{
		Items items = new Items();
		AccountState account = new AccountState(loggedOut(), items, null);
		account.beginPass();
		assertTrue(account.ownsCannon());
		assertTrue(account.canTeleportHome());
		items.owned = false;
		assertTrue(account.ownsCannon());
		assertTrue(account.canTeleportHome());
		account.endPass();
		assertFalse(account.ownsCannon());
		assertFalse(account.canTeleportHome());
		// and a new pass starts from nothing
		account.beginPass();
		assertFalse(account.ownsCannon());
		items.owned = true;
		assertFalse(account.ownsCannon());
		account.endPass();
		assertTrue(account.ownsCannon());
	}

	@Test
	public void aPassInsideAPassEndsWithTheOuterOne()
	{
		Items items = new Items();
		AccountState account = new AccountState(loggedOut(), items, null);
		account.beginPass();
		assertTrue(account.ownsCannon());
		account.beginPass();
		items.owned = false;
		assertTrue(account.ownsCannon());
		account.endPass();
		assertTrue("the outer pass still runs", account.ownsCannon());
		account.endPass();
		assertFalse(account.ownsCannon());
	}

	@Test
	public void anEndWithoutAStartChangesNothing()
	{
		Items items = new Items();
		AccountState account = new AccountState(loggedOut(), items, null);
		account.endPass();
		account.endPass();
		assertTrue(account.ownsCannon());
		items.owned = false;
		assertFalse("no pass is running, so this looked again", account.ownsCannon());
		account.beginPass();
		assertFalse(account.ownsCannon());
		items.owned = true;
		assertFalse("one start after stray ends is a pass", account.ownsCannon());
		account.endPass();
		assertTrue(account.ownsCannon());
	}

	@Test
	public void fairyRingsStayShutWithoutTheQuest()
	{
		Items items = new Items();
		AccountState account = new AccountState(loggedOut(), items, null);
		account.beginPass();
		assertFalse(account.fairyRingsUsable());
		assertFalse(account.fairyRingsUsable());
		account.endPass();
		// the quest is asked first; with no answer there the staffs are never looked for
		assertEquals(0, items.asked);
	}
}
