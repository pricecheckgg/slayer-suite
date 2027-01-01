package com.slayersuite.advisor;

import com.google.gson.Gson;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.runelite.api.Client;
import net.runelite.api.GameObject;
import net.runelite.api.GameState;
import net.runelite.api.ObjectComposition;
import net.runelite.api.WorldView;
import net.runelite.api.events.GameObjectSpawned;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What the house scanner keeps of a stay: only a house counts, and each stay replaces the list. */
public class HouseVisitTest
{
	/** One of the map squares a house is built from, and one that belongs to another instance. */
	private static final int HOUSE = 7790;
	private static final int ELSEWHERE = 12889;

	/** One answer of a stand-in for a client interface. */
	private interface Answer
	{
		Object to(Object[] args);
	}

	/** Stands in for an interface: the named answers, and nothing (0, false, null) for every other question. */
	private static <T> T stand(Class<T> type, Map<String, Answer> answers)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
		{
			Answer answer = answers.get(method.getName());
			if (answer != null)
			{
				return answer.to(args);
			}
			Class<?> r = method.getReturnType();
			if (r == boolean.class)
			{
				return false;
			}
			if (r == int.class)
			{
				return 0;
			}
			if (r == long.class)
			{
				return 0L;
			}
			return null;
		}));
	}

	/** The loaded area as the scanner sees it through the client. */
	private static final class Area
	{
		boolean instance;
		int[] regions = {};
		final Map<Integer, String> names = new HashMap<>();
		int nextId = 1;

		Client client()
		{
			Map<String, Answer> world = new HashMap<>();
			world.put("isInstance", a -> instance);
			world.put("getMapRegions", a -> regions);
			WorldView view = stand(WorldView.class, world);
			Map<String, Answer> answers = new HashMap<>();
			answers.put("getTopLevelWorldView", a -> view);
			answers.put("getObjectDefinition", a ->
			{
				String name = names.get((Integer) a[0]);
				Map<String, Answer> def = new HashMap<>();
				def.put("getName", b -> name);
				return stand(ObjectComposition.class, def);
			});
			return stand(Client.class, answers);
		}

		GameObjectSpawned object(String name)
		{
			int id = nextId++;
			names.put(id, name);
			Map<String, Answer> answers = new HashMap<>();
			answers.put("getId", a -> id);
			GameObjectSpawned e = new GameObjectSpawned();
			e.setGameObject(stand(GameObject.class, answers));
			return e;
		}
	}

	private final Area area = new Area();
	private final HouseScanner scanner = new HouseScanner(area.client(), null, new Gson());

	private int ticks;

	private void state(GameState state)
	{
		GameStateChanged e = new GameStateChanged();
		e.setGameState(state);
		scanner.onGameStateChanged(e);
	}

	private void tick()
	{
		// the tenth tick after a change saves the list, and a test has no profile to save it to
		assertTrue("keep a test under ten ticks", ++ticks < 10);
		scanner.onGameTick(new GameTick());
	}

	/** A loading screen into an area, the objects it announces, and two ticks of standing in it. */
	private void enter(boolean instance, int region, String... objects)
	{
		area.instance = instance;
		area.regions = new int[]{region, region + 1};
		state(GameState.LOADING);
		state(GameState.LOGGED_IN);
		for (String o : objects)
		{
			scanner.onGameObjectSpawned(area.object(o));
		}
		tick();
		tick();
	}

	private Set<String> furniture()
	{
		return new TreeSet<>(scanner.facilities());
	}

	private static Set<String> set(String... names)
	{
		return new TreeSet<>(Arrays.asList(names));
	}

	@Test
	public void aStayInAHouseIsTakenIn()
	{
		enter(true, HOUSE, "Fairy ring", "Kharyrll Portal", "Exit portal", "Bed", "Portal Nexus", "null");
		assertEquals(set("fairy ring", "kharyrll portal"), furniture());
		assertTrue(scanner.has("fairy ring"));
		assertTrue(scanner.has("portal nexus"));
		assertFalse(scanner.has("spirit tree"));
	}

	@Test
	public void anotherInstanceIsNotAHouse()
	{
		enter(true, HOUSE, "Fairy ring");
		// an arena with an obelisk and a portal of its own
		enter(true, ELSEWHERE, "Obelisk", "Blue portal", "Spirit tree", "Portal Nexus");
		assertEquals(set("fairy ring"), furniture());
		assertFalse(scanner.has("portal nexus"));
		// and nothing of it is carried into the next house
		enter(true, HOUSE, "Fairy ring");
		assertEquals(set("fairy ring"), furniture());
	}

	@Test
	public void anInstanceBeforeAnyHouseLeavesTheListEmpty()
	{
		enter(true, ELSEWHERE, "Obelisk", "Blue portal");
		assertTrue(furniture().isEmpty());
		assertFalse(scanner.has("obelisk"));
	}

	@Test
	public void theOpenWorldIsNotLookedAt()
	{
		enter(false, 12850, "Fairy ring", "Spirit tree");
		assertTrue(furniture().isEmpty());
	}

	@Test
	public void eachStayReplacesTheList()
	{
		enter(true, HOUSE, "Fairy ring", "Kharyrll Portal", "Lunar Isle Portal");
		assertEquals(set("fairy ring", "kharyrll portal", "lunar isle portal"), furniture());
		// one portal was taken down
		enter(false, 12850);
		enter(true, HOUSE, "Fairy ring", "Kharyrll Portal");
		assertEquals(set("fairy ring", "kharyrll portal"), furniture());
	}

	@Test
	public void someoneElsesHouseIsTheListUntilYouAreHomeAgain()
	{
		enter(true, HOUSE, "Fairy ring", "Portal Nexus");
		// a friend's house: the client cannot tell it from yours
		enter(true, HOUSE, "Ornate Jewellery Box", "Spirit tree");
		assertEquals(set("ornate jewellery box", "spirit tree"), furniture());
		assertFalse(scanner.has("portal nexus"));
		// home again: their furniture is gone from the list
		enter(true, HOUSE, "Fairy ring", "Portal Nexus");
		assertEquals(set("fairy ring"), furniture());
		assertTrue(scanner.has("portal nexus"));
		assertFalse(scanner.jewelleryBoxCovers("Amulet of glory"));
	}

	@Test
	public void aBareHouseEmptiesTheList()
	{
		enter(true, HOUSE, "Ornate Jewellery Box", "Portal Nexus");
		enter(true, HOUSE, "Bed", "Chair");
		assertTrue(furniture().isEmpty());
		assertFalse(scanner.has("portal nexus"));
	}

	@Test
	public void aHouseNotWatchedFromItsLoadingScreenOnlyAdds()
	{
		// the plugin starts while you stand in your house: no loading screen is seen and nothing is announced again
		area.instance = true;
		area.regions = new int[]{HOUSE};
		state(GameState.LOGGED_IN);
		// the list an earlier stay saved
		scanner.getHouse().facilities = set("fairy ring", "kharyrll portal");
		for (int i = 0; i < 5; i++)
		{
			tick();
		}
		assertEquals("a house seen in part takes nothing away", set("fairy ring", "kharyrll portal"), furniture());
		// something is built while you stand there
		scanner.onGameObjectSpawned(area.object("Spirit tree"));
		tick();
		assertEquals(set("fairy ring", "kharyrll portal", "spirit tree"), furniture());
	}

	@Test
	public void whatIsBuiltDuringAStayJoinsTheList()
	{
		enter(true, HOUSE, "Fairy ring");
		scanner.onGameObjectSpawned(area.object("Portal Nexus"));
		scanner.onGameObjectSpawned(area.object("Falador Portal"));
		tick();
		assertEquals(set("fairy ring", "falador portal"), furniture());
		assertTrue(scanner.has("portal nexus"));
	}

	@Test
	public void aHouseIsToldByItsMapSquares()
	{
		assertTrue(HouseScanner.houseAmong(new int[]{7790}));
		assertTrue(HouseScanner.houseAmong(new int[]{12850, 8303, 9000}));
		assertFalse(HouseScanner.houseAmong(new int[]{12850, 12889}));
		assertFalse(HouseScanner.houseAmong(new int[]{}));
		assertFalse(HouseScanner.houseAmong(null));
		// the squares a house was built from before the game moved it are no house now
		assertFalse(HouseScanner.houseAmong(new int[]{7513, 7514, 7769, 7770}));
	}

	@Test
	public void aWholeStayReplacesAndAPartOfOneAdds()
	{
		Set<String> known = new HashSet<>(Arrays.asList("fairy ring", "kharyrll portal"));
		Set<String> seen = new HashSet<>(Arrays.asList("fairy ring", "spirit tree"));
		assertEquals(set("fairy ring", "spirit tree"), HouseScanner.afterStay(known, seen, true));
		assertEquals(set("fairy ring", "kharyrll portal", "spirit tree"), HouseScanner.afterStay(known, seen, false));
		assertEquals(set("fairy ring", "spirit tree"), HouseScanner.afterStay(null, seen, false));
		assertTrue(HouseScanner.afterStay(known, new HashSet<>(), true).isEmpty());
	}
}
