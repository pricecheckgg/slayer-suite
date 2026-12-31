package com.slayersuite;

import com.google.inject.Binder;
import com.google.inject.CreationException;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.Provides;
import com.google.inject.TypeLiteral;
import com.google.inject.spi.Dependency;
import com.google.inject.spi.InjectionPoint;
import com.google.inject.spi.Message;
import com.slayersuite.advisor.SlayerSuitePanel;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Binds the plugin's parts the way the client does when it loads the plugin: the client's own services in a parent
 * injector, the plugin and what it provides in a child. A loop between two parts fails there with "Recursive load",
 * and the plugin then never starts. No unit test that builds the parts by hand can see that.
 */
public class StartupWiringTest
{
	/** The client's call, word for word: the plugin as an instance, installed as its own module. */
	@Test
	public void thePluginLoadsTheWayTheClientLoadsIt()
	{
		SlayerSuitePlugin plugin = new SlayerSuitePlugin();
		Set<Key<?>> outside = outsideKeys();
		assertFalse("the walk found nothing the client would have to provide", outside.isEmpty());
		try
		{
			client(outside).createChildInjector(binder ->
			{
				binder.bind(SlayerSuitePlugin.class).toInstance(plugin);
				binder.install(plugin);
			});
		}
		catch (CreationException e)
		{
			// every binding was made; what fails is only that this test has no client to hand over
			for (Message message : e.getErrorMessages())
			{
				assertTrue("binding the plugin failed: " + message.getMessage(), message.getCause() instanceof Unbuilt);
			}
		}
	}

	/** The same bindings without building anything, and the panel, which startUp asks the injector for. */
	@Test
	public void theFieldsAndThePanelBind()
	{
		SlayerSuitePlugin plugin = new SlayerSuitePlugin();
		Injector child = client(outsideKeys()).createChildInjector(binder ->
		{
			unbuilt(binder, Key.get(SlayerSuitePlugin.class));
			binder.install(plugin);
		});
		child.getMembersInjector(SlayerSuitePlugin.class);
		child.getBinding(SlayerSuitePanel.class);
		child.getBinding(com.slayersuite.task.SlayerMode.class);
	}

	private static Injector client(Set<Key<?>> outside)
	{
		return Guice.createInjector(binder ->
		{
			for (Key<?> key : outside)
			{
				unbuilt(binder, key);
			}
		});
	}

	/** Everything the plugin's parts ask for that is not the plugin's own: the client provides those. */
	private static Set<Key<?>> outsideKeys()
	{
		Set<Key<?>> outside = new LinkedHashSet<>();
		Set<Class<?>> seen = new HashSet<>();
		Deque<Class<?>> todo = new ArrayDeque<>();
		todo.add(SlayerSuitePlugin.class);
		todo.add(SlayerSuitePanel.class);
		for (Method method : SlayerSuitePlugin.class.getDeclaredMethods())
		{
			if (method.isAnnotationPresent(Provides.class))
			{
				for (Type parameter : method.getGenericParameterTypes())
				{
					sort(Key.get(parameter), outside, todo);
				}
			}
		}
		while (!todo.isEmpty())
		{
			Class<?> type = todo.poll();
			if (!seen.add(type) || type.isInterface())
			{
				continue;
			}
			TypeLiteral<?> literal = TypeLiteral.get(type);
			Set<InjectionPoint> points = new LinkedHashSet<>(InjectionPoint.forInstanceMethodsAndFields(literal));
			if (type != SlayerSuitePlugin.class)
			{
				points.add(InjectionPoint.forConstructorOf(literal));
			}
			for (InjectionPoint point : points)
			{
				for (Dependency<?> dependency : point.getDependencies())
				{
					sort(dependency.getKey(), outside, todo);
				}
			}
		}
		return outside;
	}

	private static void sort(Key<?> key, Set<Key<?>> outside, Deque<Class<?>> todo)
	{
		Class<?> raw = key.getTypeLiteral().getRawType();
		if (raw == com.google.inject.Provider.class || raw == javax.inject.Provider.class)
		{
			Type provided = ((ParameterizedType) key.getTypeLiteral().getType()).getActualTypeArguments()[0];
			key = key.ofType(provided);
			raw = key.getTypeLiteral().getRawType();
		}
		if (raw == Injector.class)
		{
			return;
		}
		if (raw.getName().startsWith("com.slayersuite."))
		{
			todo.add(raw);
		}
		else
		{
			outside.add(key);
		}
	}

	private static <T> void unbuilt(Binder binder, Key<T> key)
	{
		binder.bind(key).toProvider((com.google.inject.Provider<T>) () ->
		{
			throw new Unbuilt(key);
		});
	}

	private static final class Unbuilt extends RuntimeException
	{
		Unbuilt(Key<?> key)
		{
			super("not built in this test: " + key);
		}
	}
}
