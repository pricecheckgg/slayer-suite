package com.slayersuite.readiness;

import com.slayersuite.data.ItemNames;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.events.RuneScapeProfileChanged;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What is known of the bank belongs to the account it was seen on. */
public class BankMemoryTest
{
	/** A client at the login screen: nothing is read from it but that. */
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

	private static ReadinessChecker checker()
	{
		return new ReadinessChecker(loggedOut(), null, null, null, null, null, null, null, null, null);
	}

	private static Set<String> names(String... items)
	{
		Set<String> out = new HashSet<>();
		for (String item : items)
		{
			out.add(ItemNames.normalize(item));
		}
		return out;
	}

	@Test
	public void theBankIsKnownOnceSeen()
	{
		ReadinessChecker r = checker();
		assertFalse(r.owns("Dramen staff"));
		assertFalse(r.anythingRemembered());
		r.bankSeen(names("Dramen staff", "Slayer ring (8)", "Xeric's talisman (inert)"), 1000L, "one");
		assertTrue(r.owns("Dramen staff"));
		assertTrue(r.owns("Slayer ring"));
		assertTrue(r.banked("Slayer ring"));
		assertFalse(r.carries("Slayer ring"));
		assertFalse(r.owns("Xeric's talisman"));
		assertEquals(1000L, r.getBankSeenAt());
		assertTrue(r.anythingRemembered());
	}

	@Test
	public void aLaterLookReplacesTheEarlierOne()
	{
		ReadinessChecker r = checker();
		r.bankSeen(names("Dramen staff"), 1000L, "one");
		assertTrue(r.owns("Dramen staff"));
		r.bankSeen(names("Lunar staff"), 2000L, "one");
		assertFalse("the staff was withdrawn", r.owns("Dramen staff"));
		assertTrue(r.owns("Lunar staff"));
		assertEquals(2000L, r.getBankSeenAt());
	}

	@Test
	public void anotherAccountStartsWithNoBank()
	{
		ReadinessChecker r = checker();
		r.bankSeen(names("Dramen staff", "Cannon base"), 1000L, "one");
		r.onRuneScapeProfileChanged(new RuneScapeProfileChanged("one", "two"));
		assertFalse(r.owns("Dramen staff"));
		assertFalse(r.banked("Cannon base"));
		assertTrue(r.bankNames().isEmpty());
		assertEquals(0L, r.getBankSeenAt());
		assertFalse(r.anythingRemembered());
	}

	@Test
	public void loggingOutAndBackInKeepsTheBank()
	{
		ReadinessChecker r = checker();
		r.bankSeen(names("Dramen staff"), 1000L, "one");
		// the login screen has no profile
		r.onRuneScapeProfileChanged(new RuneScapeProfileChanged("one", null));
		assertTrue(r.owns("Dramen staff"));
		r.onRuneScapeProfileChanged(new RuneScapeProfileChanged(null, "one"));
		assertTrue(r.owns("Dramen staff"));
		assertEquals(1000L, r.getBankSeenAt());
	}

	@Test
	public void anotherAccountAfterTheLoginScreenStartsWithNoBank()
	{
		ReadinessChecker r = checker();
		r.bankSeen(names("Dramen staff"), 1000L, "one");
		r.onRuneScapeProfileChanged(new RuneScapeProfileChanged("one", null));
		r.onRuneScapeProfileChanged(new RuneScapeProfileChanged(null, "two"));
		assertFalse(r.owns("Dramen staff"));
		assertEquals(0L, r.getBankSeenAt());
		// and coming back to the first account does not bring the forgotten bank back
		r.onRuneScapeProfileChanged(new RuneScapeProfileChanged("two", "one"));
		assertFalse(r.owns("Dramen staff"));
	}

	@Test
	public void aBankSeenBeforeAnyProfileIsNotCarriedToOne()
	{
		ReadinessChecker r = checker();
		r.bankSeen(names("Dramen staff"), 1000L, null);
		r.onRuneScapeProfileChanged(new RuneScapeProfileChanged(null, "one"));
		assertFalse(r.owns("Dramen staff"));
	}

	@Test
	public void stoppingThePluginForgetsWhatIsCarriedAndBanked()
	{
		ReadinessChecker r = checker();
		r.bankSeen(names("Dramen staff"), 1000L, "one");
		assertTrue(r.owns("Dramen staff"));
		r.reset();
		assertFalse(r.owns("Dramen staff"));
		assertFalse(r.banked("Dramen staff"));
	}
}
