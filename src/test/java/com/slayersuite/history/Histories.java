package com.slayersuite.history;

import com.google.gson.Gson;
import com.slayersuite.SlayerSuiteConfig;
import java.lang.reflect.Proxy;
import net.runelite.api.Client;

/** Builds a history over a store in memory, with a client and settings that answer nothing. */
final class Histories
{
	private Histories()
	{
	}

	static TaskHistory over(ProfileStore store)
	{
		ClassLoader loader = Histories.class.getClassLoader();
		Client client = (Client) Proxy.newProxyInstance(loader, new Class<?>[]{Client.class},
			(proxy, method, args) -> standIn(method.getReturnType()));
		SlayerSuiteConfig config = (SlayerSuiteConfig) Proxy.newProxyInstance(loader, new Class<?>[]{SlayerSuiteConfig.class},
			(proxy, method, args) -> standIn(method.getReturnType()));
		return new TaskHistory(store, new Gson(), client, null, null, config, null, null, () -> null, null, null);
	}

	private static Object standIn(Class<?> type)
	{
		if (type == boolean.class)
		{
			return false;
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
			return 0.0;
		}
		if (type == float.class)
		{
			return 0f;
		}
		return null;
	}
}
