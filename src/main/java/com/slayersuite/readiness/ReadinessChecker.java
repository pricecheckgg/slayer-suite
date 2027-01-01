package com.slayersuite.readiness;

import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.advisor.AccountState;
import com.slayersuite.advisor.Advisor;
import com.slayersuite.advisor.ScoredLocation;
import com.slayersuite.advisor.TravelData;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.util.TreeSet;
import com.slayersuite.data.LocationRecord;
import com.slayersuite.data.ItemGroups;
import com.slayersuite.data.ItemNames;
import com.slayersuite.data.ItemRule;
import com.slayersuite.data.SlayerDataset;
import com.slayersuite.data.TaskRecord;
import com.slayersuite.task.TaskChanged;
import com.slayersuite.task.TaskTracker;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;
import lombok.Getter;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;

/**
 * Scans worn equipment, the inventory and (while open) the bank, and compares
 * them with the task record's item rules. Read-only: it never moves an item.
 */
@Singleton
public class ReadinessChecker
{
	private final Client client;
	/** Prayer points this task has cost per kill in your history, pushed by the trip tracker each tick (no injection cycle). */
	private volatile double prayerPerKill;
	private final ItemManager itemManager;
	private final SlayerDataset dataset;
	private final TaskTracker tracker;
	private final SlayerSuiteConfig config;
	private final Provider<Advisor> advisor;
	private final Provider<AccountState> account;
	private final TravelData travel;
	private final ConfigManager configManager;
	private final Gson gson;

	private static final String OWNED_KEY = "ownedItems";
	/** Normalised names of teleport and task items seen in the bank in any session, saved on the profile. */
	private final Set<String> remembered = new TreeSet<>();
	private boolean rememberedLoaded;
	private Set<String> relevant;

	private final Map<Integer, String> nameCache = new HashMap<>();
	private final Map<Integer, Boolean> edibleCache = new HashMap<>();
	/** Whether each item name seen so far is worth remembering across sessions. */
	private final Map<String, Boolean> worthRemembering = new HashMap<>();

	private final Set<String> held = new HashSet<>();
	private final Set<String> bankNames = new HashSet<>();
	/** An index over each of the three sets of names, built when first asked after the set has changed; null until then. */
	private volatile ItemIndex heldIndex;
	private volatile ItemIndex bankIndex;
	private volatile ItemIndex rememberedIndex;
	/** Item names as callers write them, to their normalised form: the same few names are asked for over and over. */
	private final Map<String, String> wanted = new java.util.concurrent.ConcurrentHashMap<>();
	/** Far more names than the data files hold; past it the cache starts over rather than grow without end. */
	private static final int WANTED_CAP = 1024;
	@Getter
	private int foodCount;
	@Getter
	private long bankSeenAt;
	/** The RuneScape profile the bank was seen on; another profile's bank is not this one. */
	private String bankSeenFor;
	@Getter
	private boolean bankOpen;
	@Getter
	private List<Missing> missing = Collections.emptyList();
	private boolean dirty = true;

	@Inject
	public ReadinessChecker(Client client, ItemManager itemManager, SlayerDataset dataset, TaskTracker tracker, SlayerSuiteConfig config,
		Provider<Advisor> advisor, Provider<AccountState> account, TravelData travel, ConfigManager configManager, Gson gson)
	{
		this.client = client;
		this.itemManager = itemManager;
		this.dataset = dataset;
		this.tracker = tracker;
		this.config = config;
		this.advisor = advisor;
		this.account = account;
		this.travel = travel;
		this.configManager = configManager;
		this.gson = gson;
	}

	/** Names worth remembering across sessions: every teleport item in travel.json and every item group member. */
	private Set<String> relevantNames()
	{
		if (relevant == null)
		{
			Set<String> r = new HashSet<>();
			for (String n : travel.itemNames())
			{
				r.add(ItemNames.normalize(n));
			}
			for (String key : dataset.getItems().keys())
			{
				ItemGroups.Group g = dataset.getItems().get(key);
				if (g != null)
				{
					for (String n : g.getNames())
					{
						r.add(ItemNames.normalize(n));
					}
				}
			}
			for (String n : new String[]{"Teleport to house", "Construction cape", "Max cape"})
			{
				r.add(ItemNames.normalize(n));
			}
			relevant = r;
		}
		return relevant;
	}

	private void loadRemembered()
	{
		remembered.clear();
		try
		{
			String json = configManager.getRSProfileConfiguration(SlayerSuiteConfig.GROUP, OWNED_KEY);
			if (json != null && !json.isEmpty())
			{
				List<String> list = gson.fromJson(json, new TypeToken<List<String>>()
				{
				}.getType());
				if (list != null)
				{
					remembered.addAll(list);
				}
			}
		}
		catch (RuntimeException e)
		{
			// nothing remembered
		}
		rememberedIndex = null;
		rememberedLoaded = true;
	}

	private void rememberBank()
	{
		if (configManager.getRSProfileKey() == null)
		{
			return;
		}
		if (!rememberedLoaded)
		{
			loadRemembered();
		}
		Set<String> rel = relevantNames();
		boolean changed = false;
		for (String n : bankNames)
		{
			if (worthRemembering(n, rel) && remembered.add(n))
			{
				changed = true;
			}
		}
		for (String n : held)
		{
			if (worthRemembering(n, rel) && remembered.add(n))
			{
				changed = true;
			}
		}
		if (changed)
		{
			rememberedIndex = null;
			try
			{
				configManager.setRSProfileConfiguration(SlayerSuiteConfig.GROUP, OWNED_KEY, gson.toJson(new ArrayList<>(remembered)));
			}
			catch (RuntimeException e)
			{
				// ignore
			}
		}
	}

	/** The answer for a name never changes, and every deposit and withdrawal asks it again for the whole bank. */
	private boolean worthRemembering(String normalised, Set<String> rel)
	{
		Boolean known = worthRemembering.get(normalised);
		if (known == null)
		{
			known = matchesRelevant(normalised, rel);
			worthRemembering.put(normalised, known);
		}
		return known;
	}

	/** True when the name is one of the relevant names, or starts with one followed by a space or an opening bracket. */
	static boolean matchesRelevant(String normalised, Set<String> rel)
	{
		if (rel.contains(normalised))
		{
			return true;
		}
		// the few starts of this name that end before a space or a bracket, not every relevant name against it
		for (int i = 0; i < normalised.length(); i++)
		{
			char c = normalised.charAt(i);
			if ((c == ' ' || c == '(') && rel.contains(normalised.substring(0, i)))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * You own the item: carried or worn now, seen in the bank this session, or seen in any earlier
	 * session. Charge variants count ("Slayer ring (eternal)"), dead ones do not ("(inert)", "(uncharged)").
	 * A lookup, not a walk: the ranking asks this for every teleport of every spot. Client thread.
	 */
	public boolean owns(String itemName)
	{
		if (!rememberedLoaded && client.getGameState() == GameState.LOGGED_IN)
		{
			loadRemembered();
		}
		String want = wanted(itemName);
		if (want.isEmpty())
		{
			return false;
		}
		return heldIndex().owns(want) || bankIndex().owns(want) || rememberedIndex().owns(want);
	}

	/** Carried or worn now: the item itself or a variant that is not inert, uncharged or empty. Client thread. */
	public boolean carries(String itemName)
	{
		return heldIndex().holds(wanted(itemName));
	}

	/** In the bank the last time it was open, by the same rule as {@link #carries}. Client thread. */
	public boolean banked(String itemName)
	{
		return bankIndex().holds(wanted(itemName));
	}

	private String wanted(String itemName)
	{
		if (itemName == null)
		{
			return "";
		}
		String want = wanted.get(itemName);
		if (want == null)
		{
			if (wanted.size() >= WANTED_CAP)
			{
				wanted.clear();
			}
			want = ItemNames.normalize(itemName);
			wanted.put(itemName, want);
		}
		return want;
	}

	private ItemIndex heldIndex()
	{
		ItemIndex index = heldIndex;
		if (index == null)
		{
			index = new ItemIndex(held);
			heldIndex = index;
		}
		return index;
	}

	private ItemIndex bankIndex()
	{
		ItemIndex index = bankIndex;
		if (index == null)
		{
			index = new ItemIndex(bankNames);
			bankIndex = index;
		}
		return index;
	}

	private ItemIndex rememberedIndex()
	{
		ItemIndex index = rememberedIndex;
		if (index == null)
		{
			index = new ItemIndex(remembered);
			rememberedIndex = index;
		}
		return index;
	}

	public boolean anythingRemembered()
	{
		return bankSeenAt > 0 || !remembered.isEmpty();
	}

	public void setPrayerPerKill(double perKill)
	{
		prayerPerKill = perKill;
	}

	public void reset()
	{
		held.clear();
		bankNames.clear();
		heldIndex = null;
		bankIndex = null;
		foodCount = 0;
		bankOpen = false;
		missing = Collections.emptyList();
		dirty = true;
	}

	public boolean hasGroup(String groupKey)
	{
		return dataset.getItems().satisfied(groupKey, held);
	}

	public boolean holds(String itemName)
	{
		return held.contains(ItemNames.normalize(itemName));
	}

	public Set<String> heldNames()
	{
		return Collections.unmodifiableSet(held);
	}

	/** Normalised names of everything seen in the bank the last time it was open. */
	public Set<String> bankNames()
	{
		return Collections.unmodifiableSet(bankNames);
	}

	public List<Missing> requiredMissing()
	{
		List<Missing> out = new ArrayList<>();
		for (Missing m : missing)
		{
			if (m.isRequired())
			{
				out.add(m);
			}
		}
		return out;
	}

	public boolean isReady()
	{
		return requiredMissing().isEmpty();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.LOGGED_IN)
		{
			dirty = true;
		}
		else if (e.getGameState() == GameState.LOGIN_SCREEN)
		{
			bankOpen = false;
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		int id = e.getContainerId();
		if (id == InventoryID.INV || id == InventoryID.WORN)
		{
			rescanHeld();
			dirty = true;
		}
		else if (id == InventoryID.BANK)
		{
			rescanBank(e.getItemContainer());
			dirty = true;
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded e)
	{
		if (e.getGroupId() == InterfaceID.BANKMAIN)
		{
			bankOpen = true;
			ItemContainer bank = client.getItemContainer(InventoryID.BANK);
			if (bank != null)
			{
				rescanBank(bank);
			}
			rescanHeld();
			dirty = true;
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed e)
	{
		if (e.getGroupId() == InterfaceID.BANKMAIN)
		{
			bankOpen = false;
			dirty = true;
		}
	}

	@Subscribe
	public void onTaskChanged(TaskChanged e)
	{
		dirty = true;
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		if (dirty)
		{
			if (held.isEmpty() && foodCount == 0)
			{
				rescanHeld();
			}
			recompute();
			dirty = false;
		}
	}

	private void rescanHeld()
	{
		held.clear();
		foodCount = 0;
		scanInto(client.getItemContainer(InventoryID.INV), held, true);
		scanInto(client.getItemContainer(InventoryID.WORN), held, false);
		heldIndex = null;
	}

	private void rescanBank(ItemContainer bank)
	{
		Set<String> names = new HashSet<>();
		scanInto(bank, names, false);
		bankSeen(names, System.currentTimeMillis(), configManager.getRSProfileKey());
		rememberBank();
	}

	/** The bank as just read: its item names, when, and the RuneScape profile it belongs to. */
	void bankSeen(Set<String> names, long at, String profile)
	{
		bankNames.clear();
		bankNames.addAll(names);
		bankIndex = null;
		bankSeenAt = at;
		bankSeenFor = profile;
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged e)
	{
		rememberedLoaded = false;
		String now = e.getNewProfile();
		if (now != null && !now.equals(bankSeenFor))
		{
			// another account: its bank has not been seen, and the last one's bank says nothing about it.
			// Logging out leaves no profile and keeps the bank, so the same account finds it again.
			bankNames.clear();
			bankIndex = null;
			bankSeenAt = 0;
			bankSeenFor = null;
			dirty = true;
		}
	}

	private void scanInto(ItemContainer container, Set<String> names, boolean countFood)
	{
		if (container == null)
		{
			return;
		}
		for (Item item : container.getItems())
		{
			if (item == null || item.getId() <= 0)
			{
				continue;
			}
			int id = item.getId();
			String name = nameCache.get(id);
			Boolean edible = edibleCache.get(id);
			if (name == null || edible == null)
			{
				ItemComposition comp = itemManager.getItemComposition(id);
				name = ItemNames.normalize(comp.getName());
				edible = hasAction(comp, "Eat");
				nameCache.put(id, name);
				edibleCache.put(id, edible);
			}
			names.add(name);
			if (countFood && edible)
			{
				foodCount += Math.max(1, item.getQuantity());
			}
		}
	}

	/** You carry a cannon: say when it cannot be used where you are, or where you are going. */
	private void cannonWarnings(TaskRecord rec, List<Missing> out)
	{
		try
		{
			if (!account.get().questFinished("DWARF_CANNON") && client.getGameState() == net.runelite.api.GameState.LOGGED_IN)
			{
				out.add(new Missing("Dwarf Cannon quest", "you cannot set a cannon up before finishing it", false, false));
			}
		}
		catch (RuntimeException e)
		{
			// quest state unavailable; say nothing
		}
		boolean immune = rec != null && rec.cannonImmune();
		LocationRecord here = tracker.getCurrentLocation();
		if (here != null)
		{
			if (immune)
			{
				out.add(new Missing("Cannon is useless here", "the monsters are immune to cannon damage", false, false));
			}
			else if (Boolean.FALSE.equals(here.getCannon()))
			{
				out.add(new Missing("Cannon cannot be placed here", here.getName() + " does not allow one", false, false));
			}
			return;
		}
		if (bankOpen)
		{
			Advisor a = advisor.get();
			LocationRecord dest = a.getDestination();
			if (dest == null)
			{
				ScoredLocation best = a.best();
				dest = best == null ? null : best.getLocation();
			}
			if (dest != null)
			{
				if (immune)
				{
					out.add(new Missing("Leave the cannon", "the task monsters are immune to it", false, false));
				}
				else if (Boolean.FALSE.equals(dest.getCannon()))
				{
					out.add(new Missing("Leave the cannon", dest.getName() + " does not allow one", false, false));
				}
			}
		}
	}

	private static boolean hasAction(ItemComposition comp, String action)
	{
		String[] actions = comp.getInventoryActions();
		if (actions == null)
		{
			return false;
		}
		for (String a : actions)
		{
			if (action.equalsIgnoreCase(a))
			{
				return true;
			}
		}
		return false;
	}

	private void recompute()
	{
		TaskRecord rec = tracker.getRecord();
		if (!tracker.hasTask())
		{
			missing = Collections.emptyList();
			return;
		}
		ItemGroups items = dataset.getItems();
		List<Missing> out = new ArrayList<>();
		boolean hasPoisonRule = false;
		if (rec != null)
		{
			for (ItemRule rule : rec.allRules())
			{
				List<String> groups = rule.getAnyOf();
				if (groups == null || groups.isEmpty())
				{
					continue;
				}
				if (groups.contains("antipoison") || groups.contains("antivenom"))
				{
					hasPoisonRule = true;
				}
				if (!rule.isRequired() && !config.readinessRecommended())
				{
					continue;
				}
				if (!items.anySatisfied(groups, held))
				{
					out.add(new Missing(items.describe(groups), rule.getWhy(), rule.isRequired(), items.anySatisfied(groups, bankNames)));
				}
			}
			if (!hasPoisonRule && config.readinessRecommended() && rec.anyPoisonous() && !items.satisfied("antipoison", held))
			{
				String key = rec.anyVenomous() ? "antivenom" : "antipoison";
				out.add(new Missing(items.label(key), rec.anyVenomous() ? "the monsters inflict venom" : "the monsters poison", false, items.satisfied(key, bankNames)));
			}
			if (config.readinessPrayer() && prayerPerKill > 0.2 && !items.satisfied("prayer_restore", held))
			{
				out.add(new Missing(items.label("prayer_restore"), "this task has cost you prayer points before", false, items.satisfied("prayer_restore", bankNames)));
			}
		}
		if (config.readinessFood() && foodCount == 0)
		{
			out.add(new Missing("Food", "nothing edible in your inventory", false, true));
		}
		if (config.readinessCannon() && items.satisfied("cannon_parts", held))
		{
			if (!items.satisfied("cannonballs", held))
			{
				out.add(new Missing(items.label("cannonballs"), "you carry a cannon", true, items.satisfied("cannonballs", bankNames)));
			}
			cannonWarnings(rec, out);
		}
		missing = out;
	}
}
