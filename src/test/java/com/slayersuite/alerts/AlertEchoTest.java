package com.slayersuite.alerts;

import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.task.SlayerMode;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.ChatMessage;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The client posts a chat event for every line a plugin prints, on the same thread, before the print returns.
 * An alert whose own line reads like its trigger would raise itself again without end, and the game's thread
 * would die of it. These tests print through a client that echoes the way the real one does.
 */
public class AlertEchoTest
{
	private final List<String> printed = new ArrayList<>();
	private AlertEngine engine;

	@Test
	public void aCannonRunningDryIsPrintedOnce()
	{
		engine().onChatMessage(game("Your cannon is out of ammo!"));
		assertEquals(1, printed.size());
		assertTrue(printed.get(0).contains("Cannon is out of ammo"));
	}

	@Test
	public void aBrokenCannonIsPrintedOnce()
	{
		engine().onChatMessage(game("Your cannon has broken!"));
		assertEquals(1, printed.size());
		assertTrue(printed.get(0).contains("Cannon has broken"));
	}

	@Test
	public void aDecayingCannonIsPrintedOnce()
	{
		engine().onChatMessage(game("Your cannon is about to decay!"));
		assertEquals(1, printed.size());
		assertTrue(printed.get(0).contains("Cannon is about to decay"));
	}

	@Test
	public void theGameSayingItAgainIsANewAlert()
	{
		AlertEngine e = engine();
		e.onChatMessage(game("Your cannon is out of ammo!"));
		e.onChatMessage(game("Your cannon is out of ammo!"));
		assertEquals(2, printed.size());
	}

	@Test
	public void thePluginsOwnLinesAreNeverReadAsGameLines()
	{
		assertEquals("Cannon is out of ammo", AlertEngine.cannonAlert("Your cannon is out of ammo!"));
		assertEquals("Cannon has broken", AlertEngine.cannonAlert("Your cannon has broken!"));
		assertEquals("Cannon is about to decay", AlertEngine.cannonAlert("Your cannon is about to decay!"));
		for (String text : new String[]{"Cannon is out of ammo", "Cannon has broken", "Cannon is about to decay"})
		{
			assertNull(AlertEngine.cannonAlert("<col=ff5050>Slayer Suite:</col> " + text));
			assertNull(AlertEngine.cannonAlert("Slayer Suite: " + text));
		}
		assertNull(AlertEngine.cannonAlert("You pick up the cannon."));
		assertNull(AlertEngine.cannonAlert(null));
	}

	@Test
	public void goadingIsSaidOnceBeforeItEndsAndOnceWhenItHas()
	{
		// a fresh dose is a hundred steps of six ticks
		assertNull(AlertEngine.goadingAlert(0, 100));
		assertNull(AlertEngine.goadingAlert(100, 99));
		assertNull(AlertEngine.goadingAlert(10, 9));
		assertEquals("Goading potion wears off in 29s", AlertEngine.goadingAlert(9, 8));
		assertNull("said once, not on every step after", AlertEngine.goadingAlert(8, 7));
		assertEquals("Goading potion has worn off", AlertEngine.goadingAlert(1, 0));
		assertNull(AlertEngine.goadingAlert(0, 0));
		// another dose near the end puts the timer back up: nothing to say
		assertNull(AlertEngine.goadingAlert(3, 100));
		// logging in with little left is still worth the warning once it crosses
		assertNull(AlertEngine.goadingAlert(0, 5));
	}

	private static ChatMessage game(String text)
	{
		ChatMessage m = new ChatMessage();
		m.setType(ChatMessageType.GAMEMESSAGE);
		m.setMessage(text);
		return m;
	}

	/** An engine on a client that posts a chat event for what is printed, as the real client does. */
	private AlertEngine engine()
	{
		ClassLoader loader = getClass().getClassLoader();
		SlayerSuiteConfig config = (SlayerSuiteConfig) Proxy.newProxyInstance(loader, new Class<?>[]{SlayerSuiteConfig.class},
			(proxy, method, args) -> standIn(method.getReturnType(), true));
		Client client = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class}, (proxy, method, args) ->
		{
			if (method.getName().equals("getGameState"))
			{
				return GameState.LOGGED_IN;
			}
			if (method.getName().equals("addChatMessage"))
			{
				printed.add((String) args[2]);
				if (printed.size() > 20)
				{
					throw new AssertionError("the alert raised itself again from its own chat line");
				}
				if (args.length == 4 || Boolean.TRUE.equals(args[4]))
				{
					ChatMessage echo = new ChatMessage();
					echo.setType((ChatMessageType) args[0]);
					echo.setMessage((String) args[2]);
					engine.onChatMessage(echo);
				}
				return null;
			}
			return standIn(method.getReturnType(), false);
		});
		SlayerMode slaying = new SlayerMode(null, null, null)
		{
			@Override
			public boolean active()
			{
				return true;
			}
		};
		engine = new AlertEngine(client, config, null, null, null, null, null, () -> slaying, () -> null);
		return engine;
	}

	private static Object standIn(Class<?> type, boolean yes)
	{
		if (type == boolean.class)
		{
			return yes;
		}
		if (type == int.class)
		{
			return 0;
		}
		if (type == long.class)
		{
			return 0L;
		}
		if (type == double.class)
		{
			return 0d;
		}
		if (type == float.class)
		{
			return 0f;
		}
		return null;
	}
}
