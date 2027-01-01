package com.slayersuite.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.slayersuite.SlayerSuiteConfig;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The route service end to end, with a stand-in for the client: its searches run on the search
 * thread with that thread's buffers, one after another, and what it publishes is what a search
 * with buffers of its own finds.
 */
public class RouteServiceSearchTest
{
	static final WorldPoint LUMBRIDGE = new WorldPoint(3222, 3218, 0);
	static final WorldPoint GRAND_EXCHANGE = new WorldPoint(3164, 3487, 0);
	static final WorldPoint DRAYNOR = new WorldPoint(3093, 3244, 0);
	static final WorldPoint VARROCK = new WorldPoint(3212, 3424, 0);

	private final AtomicReference<WorldPoint> standing = new AtomicReference<>(LUMBRIDGE);
	private RouteService service;

	@Before
	public void start() throws Exception
	{
		Player player = (Player) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Player.class}, (proxy, method, args) ->
			method.getName().equals("getWorldLocation") ? standing.get() : blank(method.getReturnType()));
		Client client = (Client) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Client.class}, (proxy, method, args) ->
		{
			switch (method.getName())
			{
				case "getLocalPlayer":
					return player;
				case "getGameState":
					return GameState.LOGGED_IN;
				case "isClientThread":
					return true;
				case "getRealSkillLevel":
					return 99;
				default:
					return blank(method.getReturnType());
			}
		});
		SlayerSuiteConfig config = (SlayerSuiteConfig) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{SlayerSuiteConfig.class}, (proxy, method, args) -> blank(method.getReturnType()));
		service = new RouteService(client, config);
		service.start();
		for (int i = 0; i < 600 && !service.ready(); i++)
		{
			Thread.sleep(50);
		}
		assertTrue("the map and the transports loaded", service.ready());
	}

	@After
	public void stop()
	{
		service.stop();
	}

	private static Object blank(Class<?> type)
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

	/** What the stand-in client lets you use: nothing that asks for a quest, an item or a fairy ring; every level is 99 and every var is 0. */
	private Set<Transport> usable()
	{
		Set<Transport> out = new HashSet<>();
		for (Transport t : service.table().all())
		{
			boolean vars = true;
			for (Transport.VarCheck c : t.varbits)
			{
				vars &= c.holds(0);
			}
			for (Transport.VarCheck c : t.varplayers)
			{
				vars &= c.holds(0);
			}
			if (!t.needsItems && t.quests.isEmpty() && vars && t.kind != Transport.Kind.FAIRY_RING)
			{
				out.add(t);
			}
		}
		return out;
	}

	private Planner.Plan await(WorldPoint target) throws InterruptedException
	{
		for (int i = 0; i < 1200; i++)
		{
			Planner.Plan p = service.plan();
			if (p != null && target.equals(service.getTarget()) && p.route != null && p.route.end() == Router.walkableNear(service.map(), Packed.of(target)))
			{
				return p;
			}
			Thread.sleep(25);
		}
		throw new AssertionError("no plan for " + target);
	}

	private void assertSameAsASearchOfItsOwn(WorldPoint from, WorldPoint to, Planner.Plan published)
	{
		int goal = Router.walkableNear(service.map(), Packed.of(to));
		Planner.Plan own = Planner.plan(service.map(), service.table(), usable(), Packed.of(from), goal, Collections.emptyList(), false, SearchBudget.cap(Runtime.getRuntime().maxMemory()), 60_000_000_000L, 100);
		assertTrue(own.reached());
		assertEquals(own.ticks, published.ticks);
		assertEquals(ReferenceSearch.Found.of(own.route), ReferenceSearch.Found.of(published.route));
	}

	@Test
	public void plansComeFromTheSearchThreadAndMatchASearchOfTheirOwn() throws Exception
	{
		service.setTarget(GRAND_EXCHANGE);
		Planner.Plan first = await(GRAND_EXCHANGE);
		assertTrue(service.reached());
		assertSameAsASearchOfItsOwn(LUMBRIDGE, GRAND_EXCHANGE, first);
		assertNotNull(service.current());
		List<Integer> firstTiles = new ArrayList<>(service.current().tiles);

		// a second pin, searched with the buffers the first search left
		service.setTarget(DRAYNOR);
		Planner.Plan second = await(DRAYNOR);
		assertSameAsASearchOfItsOwn(LUMBRIDGE, DRAYNOR, second);
		assertEquals("the first route is untouched by the search after it", firstTiles, first.route.tiles);

		// pins set one on top of the other: each new one cancels the search before it, and the last one stands
		standing.set(VARROCK);
		service.setTarget(GRAND_EXCHANGE);
		service.setTarget(LUMBRIDGE);
		service.setTarget(DRAYNOR);
		service.setTarget(GRAND_EXCHANGE);
		Planner.Plan last = await(GRAND_EXCHANGE);
		assertEquals(Packed.of(VARROCK), last.start);
		assertSameAsASearchOfItsOwn(VARROCK, GRAND_EXCHANGE, last);

		// the service's thread is a search thread, the kind that owns its buffers
		int searchThreads = 0;
		for (Thread t : Thread.getAllStackTraces().keySet())
		{
			if (t.getName().equals(SearchThread.NAME) && t.isAlive())
			{
				assertTrue(t instanceof SearchThread);
				searchThreads++;
			}
		}
		assertTrue(searchThreads >= 1);
	}

	@Test
	public void estimatesShareTheThreadAndTheBuffers() throws Exception
	{
		List<RouteService.Target> spots = Arrays.asList(
			new RouteService.Target("Draynor", Packed.of(DRAYNOR), Collections.emptyList()),
			new RouteService.Target("Lumbridge swamp", Packed.of(3200, 3180, 0), Collections.emptyList()));
		CountDownLatch done = new CountDownLatch(1);
		AtomicReference<Map<String, Integer>> answer = new AtomicReference<>();
		AtomicReference<Thread> thread = new AtomicReference<>();
		// a pin searched at the same time: the estimates wait their turn behind it
		service.setTarget(GRAND_EXCHANGE);
		service.estimate(spots, ticks ->
		{
			answer.set(ticks);
			thread.set(Thread.currentThread());
			done.countDown();
		});
		assertTrue(done.await(60, TimeUnit.SECONDS));
		assertTrue(thread.get() instanceof SearchThread);
		Set<Transport> usable = usable();
		for (RouteService.Target t : spots)
		{
			Planner.Plan own = Planner.plan(service.map(), service.table(), usable, Packed.of(LUMBRIDGE), Router.walkableNear(service.map(), t.tile), t.landings, false, 300_000, 60_000_000_000L, 0);
			assertTrue(own.reached());
			int ticks = answer.get().get(t.key);
			// an estimate has 0.8 s; on a very slow machine it may give up, and says so with -1
			assertTrue(t.key + ": " + ticks + " against " + own.ticks, ticks == own.ticks || ticks == -1);
		}
		Planner.Plan pinned = await(GRAND_EXCHANGE);
		assertSameAsASearchOfItsOwn(LUMBRIDGE, GRAND_EXCHANGE, pinned);
	}

	@Test
	public void noPinMeansNoPlan() throws Exception
	{
		service.setTarget(GRAND_EXCHANGE);
		await(GRAND_EXCHANGE);
		service.setTarget(null);
		assertNull(service.plan());
		assertNull(service.current());
		assertEquals(0, service.remainingTiles());
	}
}
