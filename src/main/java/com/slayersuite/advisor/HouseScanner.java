package com.slayersuite.advisor;

import com.google.gson.Gson;
import com.slayersuite.SlayerSuiteConfig;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.ObjectComposition;
import net.runelite.api.WorldView;
import net.runelite.api.events.GameObjectSpawned;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.RuneScapeProfileChanged;

/**
 * Remembers what teleport furniture your house has. The client only shows the
 * house while you stand in it, so every visit replaces a list saved on the
 * RuneScape profile: portals, portal nexus, jewellery box tier, mounted glory,
 * talisman, pendant and cape, fairy ring, spirit tree, spellbook altars.
 * Only a player-owned house is looked at, never another instance. The client
 * cannot tell whose house it is, so a visit to someone else's house makes the
 * list theirs until you next stand in your own.
 */
@Slf4j
@Singleton
public class HouseScanner
{
	static final String KEY = "house";
	private static final String NOT_SCANNED = "Not scanned yet: stand in your house once and I will remember its teleports.";

	/** Object names (lower case) that only exist inside a player-owned house. */
	private static final Set<String> FACILITIES = new HashSet<>(Arrays.asList(
		"portal nexus", "fairy ring", "spirit tree", "spiritual fairy tree",
		"basic jewellery box", "fancy jewellery box", "ornate jewellery box",
		"amulet of glory", "xeric's talisman", "digsite pendant", "mythical cape",
		"occult altar", "altar of the occult", "ancient altar", "lunar altar", "dark altar",
		"obelisk", "pool of restoration", "pool of revitalisation", "pool of rejuvenation", "fancy pool of rejuvenation", "ornate pool of rejuvenation"));

	/**
	 * The map squares a player-owned house is built from. The client's own Discord plugin tells a house by this list.
	 * The game has moved these squares before; the list has to move with them.
	 */
	private static final int[] HOUSE_REGIONS = {7534, 7535, 7790, 7791, 8046, 8047, 8302, 8303};
	/** Ticks a house gets to show its furniture before a visit that showed none empties the list. */
	private static final int SETTLE_TICKS = 2;

	public static class House
	{
		public Set<String> facilities = new TreeSet<>();
		public boolean nexus;
		public boolean nexusXeric;
		public boolean nexusDigsite;
		public long updated;
	}

	private final Client client;
	private final ConfigManager configManager;
	private final Gson gson;

	@Getter
	private House house = new House();
	/** The house in words, worked out on the client thread whenever the list changes: the side panel reads it from its own thread. */
	private volatile String summary = NOT_SCANNED;
	private boolean loaded;
	private boolean dirty;
	private int tick;
	/** The teleport furniture seen since the last loading screen, in whatever instance that was. */
	private final Set<String> seen = new TreeSet<>();
	private boolean seenNexus;
	/** True when something was seen that the list has not taken in yet. */
	private boolean seenNew;
	/** True when the loaded area was watched from its loading screen on, so what was seen is all it has. */
	private boolean seenWhole;
	/** Ticks spent in a house since its loading screen. */
	private int houseTicks;

	@Inject
	public HouseScanner(Client client, ConfigManager configManager, Gson gson)
	{
		this.client = client;
		this.configManager = configManager;
		this.gson = gson;
	}

	public void reset()
	{
		loaded = false;
		dirty = false;
		forgetSeen();
	}

	/** Nothing is known of the loaded area: what it holds was not watched from the start. */
	private void forgetSeen()
	{
		seen.clear();
		seenNexus = false;
		seenNew = false;
		seenWhole = false;
		houseTicks = 0;
	}

	// ---------------------------------------------------------------- persistence

	private void load()
	{
		house = new House();
		try
		{
			String json = configManager.getRSProfileConfiguration(SlayerSuiteConfig.GROUP, KEY);
			if (json != null && !json.isEmpty())
			{
				House h = gson.fromJson(json, House.class);
				if (h != null)
				{
					if (h.facilities == null)
					{
						h.facilities = new TreeSet<>();
					}
					house = h;
				}
			}
		}
		catch (RuntimeException e)
		{
			log.debug("house load failed", e);
		}
		summary = describe(house);
		loaded = true;
	}

	private void save()
	{
		if (configManager.getRSProfileKey() == null)
		{
			return;
		}
		try
		{
			house.updated = System.currentTimeMillis();
			// the first save is what makes the house count as scanned
			summary = describe(house);
			configManager.setRSProfileConfiguration(SlayerSuiteConfig.GROUP, KEY, gson.toJson(house));
			dirty = false;
		}
		catch (RuntimeException e)
		{
			log.debug("house save failed", e);
		}
	}

	// ---------------------------------------------------------------- queries

	public boolean scanned()
	{
		return house.updated > 0;
	}

	public boolean has(String facility)
	{
		if (facility == null)
		{
			return false;
		}
		String f = facility.toLowerCase(Locale.ROOT);
		if (f.equals("portal nexus"))
		{
			return house.nexus;
		}
		if (f.equals("fairy ring"))
		{
			return house.facilities.contains("fairy ring") || house.facilities.contains("spiritual fairy tree");
		}
		if (f.equals("spirit tree"))
		{
			return house.facilities.contains("spirit tree") || house.facilities.contains("spiritual fairy tree");
		}
		if (f.equals("xeric's talisman"))
		{
			return house.facilities.contains(f) || house.nexusXeric;
		}
		if (f.equals("digsite pendant"))
		{
			return house.facilities.contains(f) || house.nexusDigsite;
		}
		return house.facilities.contains(f);
	}

	/** Jewellery box tiers: basic = dueling and games; fancy adds skills and combat; ornate adds glory and wealth. */
	public boolean jewelleryBoxCovers(String itemName)
	{
		if (itemName == null)
		{
			return false;
		}
		String n = itemName.toLowerCase(Locale.ROOT);
		boolean basic = house.facilities.contains("basic jewellery box") || house.facilities.contains("fancy jewellery box") || house.facilities.contains("ornate jewellery box");
		boolean fancy = house.facilities.contains("fancy jewellery box") || house.facilities.contains("ornate jewellery box");
		boolean ornate = house.facilities.contains("ornate jewellery box");
		if (n.startsWith("ring of dueling") || n.startsWith("games necklace"))
		{
			return basic;
		}
		if (n.startsWith("skills necklace") || n.startsWith("combat bracelet"))
		{
			return fancy;
		}
		if (n.startsWith("amulet of glory") || n.startsWith("ring of wealth"))
		{
			return ornate;
		}
		return false;
	}

	public boolean hasSpellbookAltar()
	{
		return house.facilities.contains("occult altar") || house.facilities.contains("altar of the occult")
			|| house.facilities.contains("ancient altar") || house.facilities.contains("lunar altar") || house.facilities.contains("dark altar");
	}

	public Set<String> facilities()
	{
		return Collections.unmodifiableSet(house.facilities);
	}

	/** The house in words. Safe from any thread: the words are put together on the client thread when the house changes. */
	public String summary()
	{
		return summary;
	}

	static String describe(House h)
	{
		if (h.updated <= 0)
		{
			return NOT_SCANNED;
		}
		Set<String> all = new TreeSet<>(h.facilities);
		if (h.nexus)
		{
			all.add("portal nexus" + (h.nexusXeric ? " (xeric)" : "") + (h.nexusDigsite ? " (digsite)" : ""));
		}
		return all.isEmpty() ? "House scanned: no teleport furniture seen." : String.join(", ", all);
	}

	// ---------------------------------------------------------------- events

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.LOGGED_IN && !loaded)
		{
			load();
		}
		else if (e.getGameState() == GameState.LOADING)
		{
			// another area: every object in it is announced after this, so what is seen from here on is all of it
			forgetSeen();
			seenWhole = true;
		}
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged e)
	{
		load();
	}

	@Subscribe
	public void onGameObjectSpawned(GameObjectSpawned e)
	{
		WorldView wv = client.getTopLevelWorldView();
		if (wv == null || !wv.isInstance() || e.getGameObject() == null)
		{
			return;
		}
		if (!loaded)
		{
			load();
		}
		ObjectComposition def;
		try
		{
			def = client.getObjectDefinition(e.getGameObject().getId());
		}
		catch (RuntimeException ex)
		{
			return;
		}
		if (def == null || def.getName() == null)
		{
			return;
		}
		String name = def.getName().toLowerCase(Locale.ROOT).trim();
		if (name.isEmpty() || name.equals("null"))
		{
			return;
		}
		boolean portal = name.endsWith(" portal") && !name.equals("exit portal");
		if (portal || FACILITIES.contains(name))
		{
			// only noted here: whether this instance is a house is asked on the tick, once the area stands
			if (name.equals("portal nexus"))
			{
				if (!seenNexus)
				{
					seenNexus = true;
					seenNew = true;
				}
			}
			else if (seen.add(name))
			{
				seenNew = true;
				log.debug("house: found {}", name);
			}
		}
	}

	/** True in a player-owned house, yours or another player's. Client thread. */
	private boolean inHouse()
	{
		WorldView wv = client.getTopLevelWorldView();
		return wv != null && wv.isInstance() && houseAmong(wv.getMapRegions());
	}

	/** Whether one of an instance's map squares is one a house is built from. */
	static boolean houseAmong(int[] regions)
	{
		if (regions == null)
		{
			return false;
		}
		for (int region : regions)
		{
			for (int house : HOUSE_REGIONS)
			{
				if (region == house)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The furniture after a stay: what the stay showed when the house was watched from its loading screen, so a
	 * portal that is gone leaves the list; otherwise what was known with what the stay added.
	 */
	static Set<String> afterStay(Set<String> known, Set<String> seen, boolean whole)
	{
		Set<String> out = new TreeSet<>();
		if (!whole && known != null)
		{
			out.addAll(known);
		}
		out.addAll(seen);
		return out;
	}

	/** Makes what this stay has shown the house. Client thread. */
	private void takeIn()
	{
		Set<String> facilities = afterStay(house.facilities, seen, seenWhole);
		boolean nexus = seenWhole ? seenNexus : house.nexus || seenNexus;
		if (scanned() && nexus == house.nexus && facilities.equals(house.facilities))
		{
			return;
		}
		// a new set each time, never an add to the one in use: another thread may be reading that one
		house.facilities = facilities;
		house.nexus = nexus;
		if (!nexus)
		{
			house.nexusXeric = false;
			house.nexusDigsite = false;
		}
		dirty = true;
		summary = describe(house);
	}

	@Subscribe
	public void onGameTick(GameTick t)
	{
		if (!loaded)
		{
			return;
		}
		if (inHouse())
		{
			if (seenWhole && houseTicks <= SETTLE_TICKS)
			{
				houseTicks++;
			}
			// what was seen, as soon as it is seen; and a house that has shown nothing by now has nothing
			if (seenNew || (seenWhole && houseTicks == SETTLE_TICKS))
			{
				takeIn();
				seenNew = false;
			}
			if (house.nexus)
			{
				boolean xeric = client.getVarbitValue(VarbitID.POH_NEXUS_XERIC) == 1;
				boolean digsite = client.getVarbitValue(VarbitID.POH_NEXUS_DIGSITE) == 1;
				if (xeric != house.nexusXeric || digsite != house.nexusDigsite)
				{
					house.nexusXeric = xeric;
					house.nexusDigsite = digsite;
					dirty = true;
					summary = describe(house);
				}
			}
		}
		else if (seenNew)
		{
			// an instance that is no house: what stands in it is not house furniture
			forgetSeen();
		}
		if (dirty && ++tick % 10 == 0)
		{
			save();
		}
	}
}
