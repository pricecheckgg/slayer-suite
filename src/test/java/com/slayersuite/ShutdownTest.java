package com.slayersuite;

import java.lang.reflect.Method;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ClientShutdown;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * The client does not call shutDown when it closes; it posts ClientShutdown and then writes the config.
 * A plugin that keeps anything in memory between saves has to listen for it.
 */
public class ShutdownTest
{
	@Test
	public void thePluginHearsTheClientClosing() throws Exception
	{
		Method method = SlayerSuitePlugin.class.getMethod("onClientShutdown", ClientShutdown.class);
		Subscribe subscribe = method.getAnnotation(Subscribe.class);
		assertNotNull("not subscribed: the event bus would never call it", subscribe);
		// the client's own save of the config runs at priority -100, after every plugin at the default
		assertEquals(0f, subscribe.priority(), 0f);
	}
}
