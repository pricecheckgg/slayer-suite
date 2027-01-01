package com.slayersuite;

import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.TypeLiteral;
import com.google.inject.spi.Dependency;
import com.google.inject.spi.InjectionPoint;
import com.slayersuite.advisor.SlayerSuitePanel;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A part that is not a singleton is built anew for everyone who asks for it. That is harmless for a part only the
 * plugin holds, and wrong for one that two parts share, or that is fetched through a Provider: each gets its own
 * copy, and only the copy the plugin registered ever hears a game tick. This walks everything the plugin and the
 * panel ask for and fails for a shared part that is not marked as one of a kind.
 */
public class SingletonWiringTest
{
	/** Who asks for one of the plugin's own parts, and how. */
	private static final class Asked
	{
		final List<String> by = new ArrayList<>();
		boolean throughProvider;
	}

	@Test
	public void aPartAskedForTwiceOrThroughAProviderIsASingleton()
	{
		Map<Class<?>, Asked> asked = walk();
		assertTrue("the walk found the plugin's parts", asked.size() > 20);
		List<String> wrong = new ArrayList<>();
		for (Map.Entry<Class<?>, Asked> e : asked.entrySet())
		{
			Class<?> type = e.getKey();
			Asked a = e.getValue();
			if ((a.by.size() > 1 || a.throughProvider) && !singleton(type))
			{
				wrong.add(type.getSimpleName() + " is asked for by " + a.by + (a.throughProvider ? ", through a Provider," : "")
					+ " and is not a @Singleton: each would get its own copy");
			}
		}
		assertTrue(String.join("; ", wrong), wrong.isEmpty());
	}

	/** The walk must be able to see a shared part at all, or the test above proves nothing. */
	@Test
	public void theWalkSeesSharedPartsAndProviders()
	{
		Map<Class<?>, Asked> asked = walk();
		Asked advisor = asked.get(com.slayersuite.advisor.Advisor.class);
		assertTrue("the advisor is shared by many parts", advisor != null && advisor.by.size() > 3);
		boolean provider = false;
		for (Asked a : asked.values())
		{
			provider |= a.throughProvider;
		}
		assertTrue("some part is fetched through a Provider", provider);
		assertFalse("the plugin is not one of its own parts", asked.containsKey(SlayerSuitePlugin.class));
	}

	private static boolean singleton(Class<?> type)
	{
		return type.isAnnotationPresent(javax.inject.Singleton.class) || type.isAnnotationPresent(com.google.inject.Singleton.class);
	}

	/** Every one of the plugin's own classes that some constructor or injected field asks for, starting from the plugin and the panel. */
	private static Map<Class<?>, Asked> walk()
	{
		Map<Class<?>, Asked> asked = new LinkedHashMap<>();
		Set<Class<?>> seen = new HashSet<>();
		Deque<Class<?>> todo = new ArrayDeque<>();
		todo.add(SlayerSuitePlugin.class);
		todo.add(SlayerSuitePanel.class);
		while (!todo.isEmpty())
		{
			Class<?> type = todo.poll();
			if (!seen.add(type) || type.isInterface())
			{
				continue;
			}
			TypeLiteral<?> literal = TypeLiteral.get(type);
			Set<InjectionPoint> points = new HashSet<>(InjectionPoint.forInstanceMethodsAndFields(literal));
			if (type != SlayerSuitePlugin.class)
			{
				// the client builds the plugin itself; everything else is built through its constructor
				points.add(InjectionPoint.forConstructorOf(literal));
			}
			for (InjectionPoint point : points)
			{
				for (Dependency<?> dependency : point.getDependencies())
				{
					Key<?> key = dependency.getKey();
					Class<?> raw = key.getTypeLiteral().getRawType();
					boolean provider = raw == com.google.inject.Provider.class || raw == javax.inject.Provider.class;
					if (provider)
					{
						Type provided = ((ParameterizedType) key.getTypeLiteral().getType()).getActualTypeArguments()[0];
						raw = TypeLiteral.get(provided).getRawType();
					}
					if (raw == Injector.class || !raw.getName().startsWith("com.slayersuite.") || raw.isInterface())
					{
						continue;
					}
					Asked a = asked.computeIfAbsent(raw, k -> new Asked());
					a.by.add(type.getSimpleName());
					a.throughProvider |= provider;
					todo.add(raw);
				}
			}
		}
		return asked;
	}
}
