package com.slayersuite.history;

import com.google.gson.Gson;
import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.alerts.AlertEngine;
import com.slayersuite.data.DropRecord;
import com.slayersuite.data.ItemNames;
import com.slayersuite.data.MonsterRecord;
import com.slayersuite.data.SlayerDataset;
import com.slayersuite.data.TaskRecord;
import com.slayersuite.guard.AttackGuard;
import com.slayersuite.task.AssignmentStarted;
import com.slayersuite.task.KillCounted;
import com.slayersuite.task.LoginWatch;
import com.slayersuite.task.PointsSpent;
import com.slayersuite.task.TaskStored;
import com.slayersuite.task.TaskChanged;
import com.slayersuite.task.TaskFinished;
import com.slayersuite.task.TaskTracker;
import com.slayersuite.trip.TripMath;
import com.slayersuite.trip.TripTracker;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.Experience;
import net.runelite.client.eventbus.EventBus;
import net.runelite.api.GameState;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.NPC;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.Skill;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.events.StatChanged;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;

/**
 * Per-task kills per hour, Slayer experience per hour and loot value per hour,
 * measured from your own play and stored on the RuneScape profile so it follows
 * the account. Feeds the ETA before the first kills of a task and the skip advice.
 */
@Slf4j
@Singleton
public class TaskHistory
{
	static final String PREFIX = "history.";
	private static final long BREAK_GAP_MS = 4 * 60_000L;
	private static final long SAVE_EVERY_MS = 60_000L;
	private static final int ADVICE_MIN_KILLS = 20;

	private final ProfileStore store;
	private final Gson gson;
	private final Client client;
	private final TaskTracker tracker;
	private final SlayerDataset dataset;
	private final SlayerSuiteConfig config;
	private final ItemManager itemManager;
	private final EventBus eventBus;
	private final com.slayersuite.task.GameTaskTable table;
	/** Points, milestones, skip payback and block candidates, recomputed on the client thread every few seconds. */
	@Getter
	private volatile PointsSummary pointsSummary;
	private int lastMasterId = -1;
	private int pointsTick;
	private final Map<Integer, Map<String, Integer>> weightKeysCache = new HashMap<>();
	/** One line about the last finished task, ready for the clipboard. */
	@Getter
	private volatile String lastReport = "";
	/** Task name -> varbit of its "longer tasks" Slayer reward unlock. */
	private static final Map<String, Integer> LONGER_UNLOCKS = new LinkedHashMap<>();

	static
	{
		LONGER_UNLOCKS.put("Dark beasts", 4031);
		LONGER_UNLOCKS.put("Ankou", 4085);
		LONGER_UNLOCKS.put("Suqah", 4086);
		LONGER_UNLOCKS.put("Black dragons", 4087);
		LONGER_UNLOCKS.put("Iron dragons", 4088);
		LONGER_UNLOCKS.put("Steel dragons", 4088);
		LONGER_UNLOCKS.put("Abyssal demons", 4090);
		LONGER_UNLOCKS.put("Black demons", 4091);
		LONGER_UNLOCKS.put("Greater demons", 4092);
		LONGER_UNLOCKS.put("Bloodveld", 4746);
		LONGER_UNLOCKS.put("Aberrant spectres", 4747);
		LONGER_UNLOCKS.put("Aviansies", 4748);
		LONGER_UNLOCKS.put("Mithril dragons", 4749);
		LONGER_UNLOCKS.put("Cave horrors", 4750);
		LONGER_UNLOCKS.put("Dust devils", 4751);
		LONGER_UNLOCKS.put("Skeletal wyverns", 4752);
		LONGER_UNLOCKS.put("Gargoyles", 4753);
		LONGER_UNLOCKS.put("Nechryael", 4754);
		LONGER_UNLOCKS.put("Cave kraken", 4755);
		LONGER_UNLOCKS.put("Spiritual creatures", 4757);
		LONGER_UNLOCKS.put("Fossil island wyverns", 5733);
		LONGER_UNLOCKS.put("Adamant dragons", 6094);
		LONGER_UNLOCKS.put("Rune dragons", 6095);
		LONGER_UNLOCKS.put("Basilisks", 9455);
		LONGER_UNLOCKS.put("Vampyres", 10389);
		LONGER_UNLOCKS.put("Araxytes", 11022);
		LONGER_UNLOCKS.put("Revenants", 14822);
		LONGER_UNLOCKS.put("Gryphons", 15398);
		LONGER_UNLOCKS.put("Frost dragons", 15399);
		LONGER_UNLOCKS.put("Custodians", 17219);
		LONGER_UNLOCKS.put("Wyrms", 19602);
		LONGER_UNLOCKS.put("Aquanites", 19603);
	}

	@lombok.Value
	public static class BlockRow
	{
		String name;
		double share;
		double xpPerHour;
		double gainPct;
	}

	@lombok.Value
	public static class PointsSummary
	{
		int masterId;
		String master;
		int points;
		int streak;
		double avgPerTask;
		int nextBonusTask;
		int nextBonusPoints;
		int bigTask;
		int bigPoints;
		/** Your average active time per finished task; 0 when unknown. */
		long msPerTask;
		double skipPaybackTasks;
		double medianXpPerHour;
		List<BlockRow> blocks;
		List<String> tips;
	}

	/** Median xp/h over the tasks you have real rates for; 0 with fewer than three. */
	double medianXpPerHour()
	{
		return medianXpPerHour(all());
	}

	static double medianXpPerHour(List<TaskStats> stats)
	{
		List<Double> rates = new ArrayList<>();
		for (TaskStats t : stats)
		{
			if (t.getKills() >= ADVICE_MIN_KILLS && t.hasRate())
			{
				rates.add(t.xpPerHour());
			}
		}
		if (rates.size() < 3)
		{
			return 0;
		}
		rates.sort(Double::compare);
		return rates.get(rates.size() / 2);
	}

	/** Client thread. */
	private void computePointsSummary()
	{
		com.slayersuite.task.GameTaskTable.GameTask gt = tracker.getGameTask();
		if (gt != null)
		{
			lastMasterId = gt.getMasterId();
		}
		int masterId = lastMasterId;
		int streak = tracker.getTaskStreak();
		int base = PointsMath.basePoints(masterId);
		double avg = PointsMath.averagePointsPerTask(masterId);
		int nextBonus = PointsMath.nextBonusTask(streak);
		int big = PointsMath.nextBigMilestone(streak);
		List<TaskStats> stats = all();
		long activeMs = 0;
		int finished = 0;
		for (TaskStats t : stats)
		{
			activeMs += t.getActiveMs();
			finished += t.getTasksFinished();
		}
		double median = medianXpPerHour(stats);
		List<BlockRow> blocks = new ArrayList<>();
		if (masterId > 0 && median > 0)
		{
			Map<String, Integer> byKey = weightKeysCache.get(masterId);
			if (byKey == null)
			{
				byKey = new LinkedHashMap<>();
				for (Map.Entry<Integer, Integer> e : table.masterWeights(masterId).entrySet())
				{
					String name = table.taskName(e.getKey());
					TaskRecord rec = name == null ? null : dataset.find(name);
					if (rec != null)
					{
						byKey.merge(rec.getKey(), e.getValue(), Integer::sum);
					}
				}
				if (!byKey.isEmpty())
				{
					weightKeysCache.put(masterId, byKey);
				}
			}
			Map<String, Double> xph = new HashMap<>();
			for (TaskStats t : stats)
			{
				if (t.getKills() >= ADVICE_MIN_KILLS && t.hasRate())
				{
					xph.put(t.getKey(), t.xpPerHour());
				}
			}
			for (PointsMath.BlockCandidate c : PointsMath.blockCandidates(byKey, xph, median, 3))
			{
				if (c.getGainPct() < 2)
				{
					continue;
				}
				TaskStats st = statsFor(c.getKey());
				TaskRecord rec = dataset.find(c.getKey());
				String name = st != null && st.getName() != null ? st.getName() : rec != null ? rec.title() : c.getKey();
				blocks.add(new BlockRow(name, c.getShare(), c.getXpPerHour(), c.getGainPct()));
			}
		}
		List<String> tips = new ArrayList<>();
		TaskRecord rec = tracker.getRecord();
		if (rec != null && client.getGameState() == GameState.LOGGED_IN)
		{
			for (Map.Entry<String, Integer> e : LONGER_UNLOCKS.entrySet())
			{
				TaskRecord r = dataset.find(e.getKey());
				if (r != null && r.getKey().equals(rec.getKey()))
				{
					if (client.getVarbitValue(e.getValue()) == 0)
					{
						tips.add("Longer tasks of this are a Slayer reward unlock you have not bought.");
					}
					break;
				}
			}
			TaskStats st = current;
			if (st != null && st.hasRate() && median > 0)
			{
				double pct = st.xpPerHour() / median;
				if (pct >= 1.2)
				{
					tips.add("One of your better tasks: a bracelet of slaughter would stretch it.");
				}
				else if (pct <= 0.8)
				{
					tips.add("One of your weaker tasks: a bracelet of expeditious would get it over with.");
				}
			}
		}
		pointsSummary = new PointsSummary(masterId, com.slayersuite.task.GameTaskTable.masterName(masterId), tracker.getSlayerPoints(), streak, avg,
			nextBonus, base * PointsMath.milestoneMultiplier(nextBonus), big, base * PointsMath.milestoneMultiplier(big),
			finished > 0 ? activeMs / finished : 0, PointsMath.paybackTasks(PointsMath.SKIP_COST, avg), median, blocks, tips);
	}

	/** "Idle 9m, away 6m; best run idle 2m" for the current assignment, or "" when there is nothing to say. */
	public String assignmentDiagnostics()
	{
		if (assignmentKills < 10 || assignmentMs < 120_000L)
		{
			return "";
		}
		StringBuilder d = new StringBuilder();
		if (assignmentIdleMs >= 60_000L)
		{
			d.append("Idle ").append(TaskTracker.formatDuration(assignmentIdleMs));
		}
		if (assignmentAwayMs >= 60_000L)
		{
			d.append(d.length() > 0 ? ", away " : "Away ").append(TaskTracker.formatDuration(assignmentAwayMs));
		}
		TaskStats st = current;
		if (st != null && st.getBestKph() > 0 && st.getBestMs() > 0)
		{
			double kph = assignmentKills * 3_600_000.0 / assignmentMs;
			if (kph < st.getBestKph() * 0.9)
			{
				d.append(d.length() > 0 ? "; " : "").append("your best run was ").append(Math.round(st.getBestKph())).append("/h")
					.append(st.getBestIdleMs() + st.getBestAwayMs() < 60_000L ? " with under a minute idle" : " with " + TaskTracker.formatDuration(st.getBestIdleMs() + st.getBestAwayMs()) + " idle or away");
			}
		}
		int balls = trip.get().getBallsUsed();
		if (balls > 0)
		{
			d.append(d.length() > 0 ? "; " : "").append("cannon ").append(balls).append(" balls");
			if (trip.get().getBallsCost() > 0)
			{
				d.append(" (").append(TripMath.formatK(trip.get().getBallsCost())).append(")");
			}
			if (st != null && st.getCannonKph() > 0 && st.getPlainKph() > 0)
			{
				d.append(", ").append(Math.round(st.getCannonKph())).append("/h vs ").append(Math.round(st.getPlainKph())).append("/h without");
			}
		}
		return d.toString();
	}

	/** Puts the last task's one-line report on the system clipboard. */
	public boolean copyLastReport()
	{
		String r = lastReport;
		if (r == null || r.isEmpty())
		{
			return false;
		}
		try
		{
			java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(r), null);
			return true;
		}
		catch (RuntimeException e)
		{
			log.debug("clipboard unavailable", e);
			return false;
		}
	}
	private final AttackGuard guard;
	private final Provider<TripTracker> trip;

	@Getter
	private TaskStats current;
	@Getter
	private long sessionKills;
	@Getter
	private long sessionActiveMs;
	@Getter
	private long sessionXp;
	@Getter
	private long sessionGp;
	@Getter
	private String advice;
	/** The current assignment's totals, across logouts: kills, Slayer xp, loot gp, active time. */
	@Getter
	private long assignmentKills;
	@Getter
	private long assignmentXp;
	@Getter
	private long assignmentGp;
	@Getter
	private long assignmentMs;
	/** Of the assignment's active time: gaps of 20 s or more between kills, split by whether you were in a task area. */
	@Getter
	private long assignmentIdleMs;
	@Getter
	private long assignmentAwayMs;
	/**
	 * The assignment was finished, skipped or blocked. Its totals stay in memory for the completion card,
	 * but they are no longer saved, and the saved copy goes: the next assignment of this task starts from zero.
	 */
	private boolean assignmentOver;
	private static final long IDLE_GAP_MS = 20_000L;
	/** Drops from task monsters that have landed in the inventory this assignment: item id -> {quantity, value}. */
	private final Map<Integer, long[]> assignmentItems = new LinkedHashMap<>();
	/** Drops from this assignment's task kills that were never picked up: item id -> {quantity, value}. */
	private final Map<Integer, long[]> assignmentMissed = new LinkedHashMap<>();
	/** Drops the loot log saw that have not been picked up yet. */
	private final List<PickupMatcher.Pending> pending = new ArrayList<>();
	private Map<Integer, Integer> inventory = new HashMap<>();
	private boolean bankOpen;
	/** An untradeable drop from your kill lies on the ground for three minutes (300 ticks); a little slack on top. */
	private static final long PICKUP_WINDOW_MS = 185_000L;
	/** A tradeable drop vanishes after two minutes (200 ticks). */
	private static final long PICKUP_WINDOW_TRADEABLE_MS = 125_000L;
	/** A drop and the task's kill count must move within this of each other to count as a task kill. */
	private static final long KILL_MATCH_MS = 4_000L;
	private static final int PICKUP_TILES = 10;
	private long lastKillCountedAt;
	/** Lifetime slaying totals on this profile and, per skill, where they stood at its last level-up. */
	private Ledger ledger;
	private final Map<Skill, Integer> levels = new EnumMap<>(Skill.class);
	private volatile int slayerXp = -1;
	private static final String LEDGER_KEY = "ledger";
	private static final int LOG_CAP = 250;
	private long lastKillAt;
	private int lastSlayerXp = -1;
	private final LoginWatch login = new LoginWatch();
	private final SaveClock saveClock = new SaveClock(SAVE_EVERY_MS);
	/** Every stored task of one profile, parsed once and kept until one of them is saved again. Never handed out. */
	private final ProfileCache<List<TaskStats>> allCache = new ProfileCache<>();
	private boolean dirty;

	@Inject
	public TaskHistory(ConfigManager configManager, Gson gson, Client client, TaskTracker tracker, SlayerDataset dataset,
		SlayerSuiteConfig config, ItemManager itemManager, AttackGuard guard, Provider<TripTracker> trip, EventBus eventBus, com.slayersuite.task.GameTaskTable table)
	{
		this(new ConfigStore(configManager), gson, client, tracker, dataset, config, itemManager, guard, trip, eventBus, table);
	}

	/** The same history over any store; the tests keep one in memory. */
	TaskHistory(ProfileStore store, Gson gson, Client client, TaskTracker tracker, SlayerDataset dataset,
		SlayerSuiteConfig config, ItemManager itemManager, AttackGuard guard, Provider<TripTracker> trip, EventBus eventBus, com.slayersuite.task.GameTaskTable table)
	{
		this.table = table;
		this.store = store;
		this.gson = gson;
		this.client = client;
		this.tracker = tracker;
		this.dataset = dataset;
		this.config = config;
		this.itemManager = itemManager;
		this.eventBus = eventBus;
		this.guard = guard;
		this.trip = trip;
	}

	/** The plugin starts or stops: nothing is carried over. Flush first when what was measured should be kept. */
	public void reset()
	{
		forgetAccount();
		login.reset();
	}

	/**
	 * Drops everything held for an account: the task's stats, the session and assignment totals, the
	 * ledger, drops on the floor, levels, the points summary. Nothing is saved here. What an account
	 * measured is saved when it leaves the game, and each value goes to the profile it was read for.
	 */
	private void forgetAccount()
	{
		current = null;
		advice = null;
		sessionKills = sessionActiveMs = sessionXp = sessionGp = 0;
		assignmentKills = assignmentXp = assignmentGp = assignmentMs = assignmentIdleMs = assignmentAwayMs = 0;
		assignmentOver = false;
		clearLoot();
		dropLedger();
		levels.clear();
		slayerXp = -1;
		lastSlayerXp = -1;
		inventory = new HashMap<>();
		pending.clear();
		floorValue = 0;
		floorSoonestAt = 0;
		floorSoonestValue = 0;
		lastKillAt = 0;
		lastKillCountedAt = 0;
		dirty = false;
		allCache.clear();
		lastReport = "";
		pointsSummary = null;
		lastMasterId = -1;
		// the summary is made again on the second tick, once the tracker has read the new account's points
		pointsTick = -1;
	}

	/**
	 * Saves what was measured since the last save and changes nothing in memory. The task's stats and
	 * its assignment go to the profile they were read for, and so does the ledger, whichever profile is
	 * in use by now. Safe from the Swing thread, so the plugin can call it as it stops or the client closes.
	 */
	public void flush()
	{
		if (current != null && dirty)
		{
			save(snapshot());
			writeAssignment();
		}
		saveLedger();
	}

	// ---------------------------------------------------------------- persistence

	private static String keyFor(String taskName, TaskRecord rec)
	{
		if (rec != null && rec.getKey() != null)
		{
			return rec.getKey();
		}
		return taskName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
	}

	private TaskStats load(String profile, String key)
	{
		try
		{
			String json = store.get(profile, PREFIX + key);
			if (json != null && !json.isEmpty())
			{
				TaskStats s = gson.fromJson(json, TaskStats.class);
				if (s != null)
				{
					s.setKey(key);
					s.setProfile(profile);
					mergeEmptyBracketSpots(s);
					return s;
				}
			}
		}
		catch (RuntimeException e)
		{
			log.warn("Slayer Suite: history for {} could not be read; it is left as it is", key, e);
			TaskStats broken = new TaskStats();
			broken.setKey(key);
			broken.setProfile(profile);
			broken.setUnreadable(true);
			return broken;
		}
		TaskStats s = new TaskStats();
		s.setKey(key);
		s.setProfile(profile);
		return s;
	}

	/** Stores a task's stats under the profile they were read for, never under the one in use now. */
	private void save(TaskStats stats)
	{
		String profile = stats == null ? null : stats.getProfile();
		if (stats == null || stats.getKey() == null || stats.isUnreadable() || profile == null)
		{
			return;
		}
		try
		{
			store.set(profile, PREFIX + stats.getKey(), gson.toJson(stats));
			allCache.clear();
			saveClock.saved(System.currentTimeMillis());
			dirty = false;
		}
		catch (RuntimeException e)
		{
			log.debug("history save failed", e);
		}
	}

	/**
	 * Every task with stored history for this profile. The stored values are parsed once and kept until
	 * one of them is saved again; the list and the stats handed out are copies, the caller's to change.
	 * The side panel asks on the Swing thread every few seconds and the points summary on the client thread.
	 */
	public List<TaskStats> all()
	{
		List<TaskStats> out = new ArrayList<>();
		String profile = store.profile();
		if (profile == null)
		{
			return out;
		}
		List<TaskStats> kept = allCache.get(profile);
		if (kept == null)
		{
			int version = allCache.version();
			kept = readAll(profile);
			if (kept == null)
			{
				return out;
			}
			allCache.put(profile, kept, version);
		}
		for (TaskStats s : kept)
		{
			out.add(s.copy());
		}
		return out;
	}

	/** Reads and parses every stored task of a profile; null when its keys cannot be listed. */
	private List<TaskStats> readAll(String profile)
	{
		List<String> keys;
		try
		{
			keys = store.keys(profile, PREFIX);
		}
		catch (RuntimeException e)
		{
			return null;
		}
		if (keys == null)
		{
			return null;
		}
		List<TaskStats> out = new ArrayList<>();
		for (String k : keys)
		{
			int i = k.lastIndexOf(PREFIX);
			String key = i >= 0 ? k.substring(i + PREFIX.length()) : k;
			if (key.isEmpty())
			{
				continue;
			}
			TaskStats s = load(profile, key);
			if (s.getKills() > 0)
			{
				out.add(s);
			}
		}
		return out;
	}

	/** Stored stats for any task key (the current task includes this session), or null when nothing is recorded. */
	public TaskStats statsFor(String key)
	{
		if (key == null)
		{
			return null;
		}
		if (current != null && key.equals(current.getKey()))
		{
			return snapshot();
		}
		TaskStats s = load(store.profile(), key);
		return s.getKills() > 0 ? s : null;
	}

	/** The stored stats merged with what this session has measured so far. */
	public TaskStats snapshot()
	{
		if (current == null)
		{
			return null;
		}
		TaskStats s;
		synchronized (this)
		{
			TaskStats c = current;
			if (c == null)
			{
				return null;
			}
			s = c.copy();
		}
		s.add(sessionKills, sessionActiveMs, sessionXp, sessionGp);
		TripTracker t = trip.get();
		if (t != null && t.getSessionKills() >= 5)
		{
			s.setFoodPerKill(TripMath.ema(s.getFoodPerKill(), t.foodPerKill(), 0.5));
			s.setDosesPerKill(TripMath.ema(s.getDosesPerKill(), t.dosesPerKill(), 0.5));
			s.setPrayerPerKill(TripMath.ema(s.getPrayerPerKill(), t.prayerPerKill(), 0.5));
		}
		return s;
	}

	private static final String ASSIGN_KEY = "assignment";
	private static final String ASSIGNS_KEY = "assignments";
	private static final int ASSIGNS_KEPT = 3;

	static class Assignment
	{
		String key;
		long kills;
		long xp;
		long gp;
		long ms;
		long idleMs;
		long awayMs;
		/** {item id, quantity, value} per picked-up drop. */
		List<long[]> items;
		/** The same for drops left behind. */
		List<long[]> missed;
		long savedAt;
	}

	/**
	 * The saved assignments once this one is saved, or dropped because it is over: newest first, at most
	 * keep. The others are there for tasks in storage and are left as they are.
	 */
	static List<Assignment> savedAfter(java.util.Collection<Assignment> saved, Assignment a, boolean over, int keep)
	{
		Map<String, Assignment> byKey = new LinkedHashMap<>();
		for (Assignment s : saved)
		{
			if (s != null && s.key != null)
			{
				byKey.put(s.key, s);
			}
		}
		if (over)
		{
			byKey.remove(a.key);
		}
		else
		{
			byKey.put(a.key, a);
		}
		List<Assignment> list = new ArrayList<>(byKey.values());
		list.sort((x, y) -> Long.compare(y.savedAt, x.savedAt));
		return list.size() > keep ? new ArrayList<>(list.subList(0, keep)) : list;
	}

	private Map<String, Assignment> loadAssignments(String profile)
	{
		Map<String, Assignment> out = new LinkedHashMap<>();
		try
		{
			String json = store.get(profile, ASSIGNS_KEY);
			if (json != null)
			{
				Assignment[] arr = gson.fromJson(json, Assignment[].class);
				if (arr != null)
				{
					for (Assignment a : arr)
					{
						if (a != null && a.key != null)
						{
							out.put(a.key, a);
						}
					}
				}
			}
			else
			{
				// the single-slot format from before task storage was handled
				String one = store.get(profile, ASSIGN_KEY);
				Assignment a = one == null ? null : gson.fromJson(one, Assignment.class);
				if (a != null && a.key != null)
				{
					out.put(a.key, a);
				}
			}
		}
		catch (RuntimeException ignored)
		{
			// start empty
		}
		return out;
	}

	private static class Ledger
	{
		/** The RuneScape profile this ledger was read for. It is saved there and nowhere else. Not stored. */
		transient String profile;
		long kills;
		long activeMs;
		long lootValue;
		/** Picked-up drops, newest last: {item id, quantity, value, wall time}. */
		List<long[]> log = new ArrayList<>();
		/** Drops left on the floor, newest last, same shape. */
		List<long[]> missedLog = new ArrayList<>();
		long missedValue;
		/** Slayer reward points spent, and on what. */
		long skipPoints;
		long blockPoints;
		long otherPoints;
		int skips;
		int blocks;
		/** Mortimer tasks completed, as the game last reported it. */
		int mortimerTasks;
		/** Skill name -> {kills, activeMs, lootValue, wall time} when it last levelled. */
		Map<String, long[]> marks = new HashMap<>();
		/** Task keys referenced by log entries' fifth value. */
		List<String> taskKeys = new ArrayList<>();
		/** Every level reached since the plugin started watching, oldest first. */
		List<LevelRecord> levels = new ArrayList<>();
		/** Item id -> name, filled on the client thread as drops arrive, for the panel's tooltips. */
		Map<String, String> names = new HashMap<>();
		/** Per local day (yyyy-mm-dd): {kills, active ms, Slayer xp, loot value, tasks finished, best drop item id, best drop value}. */
		Map<String, long[]> days = new HashMap<>();
	}

	private static final int DAYS_KEPT = 60;

	/** Today's row of the per-day ledger, made on first use; the oldest rows go once sixty are kept. */
	private static long[] today(Ledger l)
	{
		if (l.days == null)
		{
			l.days = new HashMap<>();
		}
		String key = LocalDate.now(ZoneId.systemDefault()).toString();
		long[] row = l.days.get(key);
		if (row == null)
		{
			row = new long[]{0, 0, 0, 0, 0, -1, 0};
			l.days.put(key, row);
			while (l.days.size() > DAYS_KEPT)
			{
				String oldest = null;
				for (String k : l.days.keySet())
				{
					if (oldest == null || k.compareTo(oldest) < 0)
					{
						oldest = k;
					}
				}
				l.days.remove(oldest);
			}
		}
		else if (row.length < 7)
		{
			long[] grown = new long[]{0, 0, 0, 0, 0, -1, 0};
			System.arraycopy(row, 0, grown, 0, row.length);
			l.days.put(key, grown);
			row = grown;
		}
		return row;
	}

	/** Seven days of slaying against the seven before, from the per-day ledger. */
	@lombok.Value
	public static class WeekSummary
	{
		long kills;
		long activeMs;
		long xp;
		long loot;
		long tasks;
		int bestItemId;
		long bestValue;
		long prevKills;
		long prevActiveMs;
		long prevXp;
		long prevLoot;
		long prevTasks;
		/** Kills on each of the last seven days, oldest first, with a weekday initial for each. */
		long[] killsPerDay;
		String[] dayLabels;
		int todayIndex;
	}

	public synchronized WeekSummary week()
	{
		Ledger l = ledger();
		LocalDate today = LocalDate.now(ZoneId.systemDefault());
		long[] cur = new long[5];
		long[] prev = new long[5];
		long[] perDay = new long[7];
		String[] labels = new String[7];
		int bestId = -1;
		long bestValue = 0;
		for (int i = 0; i < 14; i++)
		{
			LocalDate d = today.minusDays(13 - i);
			long[] v = l.days == null ? null : l.days.get(d.toString());
			boolean thisWeek = i >= 7;
			if (thisWeek)
			{
				labels[i - 7] = d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH).substring(0, 1);
			}
			if (v == null)
			{
				continue;
			}
			long[] into = thisWeek ? cur : prev;
			for (int k = 0; k < 5 && k < v.length; k++)
			{
				into[k] += v[k];
			}
			if (thisWeek)
			{
				perDay[i - 7] = v[0];
				if (v.length >= 7 && v[6] > bestValue)
				{
					bestValue = v[6];
					bestId = (int) v[5];
				}
			}
		}
		return new WeekSummary(cur[0], cur[1], cur[2], cur[3], cur[4], bestId, bestValue, prev[0], prev[1], prev[2], prev[3], prev[4], perDay, labels, 6);
	}

	/** "+12%", "-8%", "new" when there was nothing before, "--" when there is nothing either way. */
	public static String percentChange(long now, long before)
	{
		if (before <= 0)
		{
			return now > 0 ? "new" : "--";
		}
		long pct = Math.round((now - before) * 100.0 / before);
		return (pct >= 0 ? "+" : "") + pct + "%";
	}

	/** One level reached, with everything slain and picked up on the way. */
	public static class LevelRecord
	{
		public String skill;
		public int level;
		public long at;
		public long kills;
		public long activeMs;
		public long lootValue;
		/** {item id, quantity, value}, best first. */
		public List<long[]> items = new ArrayList<>();
		public long missedValue;
		public List<long[]> missed = new ArrayList<>();
	}

	/** A read-only snapshot for the panel's Loot page. */
	@lombok.Value
	public static class LootSummary
	{
		/** -1 until the game has reported it this login. */
		int slayerXp;
		boolean sinceKnown;
		/** When "this level" counting started: the last Slayer level-up, or the day the plugin first ran. */
		long sinceAt;
		long sinceKills;
		long sinceMs;
		long sinceValue;
		List<LootItem> sinceItems;
		long sinceMissedValue;
		List<LootItem> sinceMissed;
		long lifeKills;
		long lifeMs;
		long lifeValue;
		List<LootItem> recentItems;
		long lifeMissedValue;
		List<LootItem> recentMissed;
		/** Slayer levels reached, newest first. */
		List<LevelRecord> slayerLevels;
		Map<Integer, String> names;
		long skipPoints;
		long blockPoints;
		long otherPoints;
		int skips;
		int blocks;
	}

	private static final int LEVELS_CAP = 120;

	/** Drops in the log after a moment, merged per item and sorted by value, at most n. */
	private List<LootItem> aggregate(Ledger l, long sinceTime, int n)
	{
		return aggregate(l.log, sinceTime, n);
	}

	private static long sumAfter(List<long[]> log, long sinceTime)
	{
		long v = 0;
		for (long[] en : log)
		{
			if (en.length >= 4 && en[3] > sinceTime)
			{
				v += en[2];
			}
		}
		return v;
	}

	/** Index of the current task's key in the ledger's list, adding it on first sight; -1 without a task. */
	private int taskIndex(Ledger l)
	{
		if (current == null || current.getKey() == null)
		{
			return -1;
		}
		int i = l.taskKeys.indexOf(current.getKey());
		if (i < 0)
		{
			l.taskKeys.add(current.getKey());
			i = l.taskKeys.size() - 1;
		}
		return i;
	}

	/** The most valuable drops picked up on a task over the whole log, best first. */
	public synchronized List<LootItem> lootForTask(String key, int n)
	{
		Ledger l = ledger();
		int idx = l.taskKeys.indexOf(key);
		if (idx < 0)
		{
			return new ArrayList<>();
		}
		List<long[]> mine = new ArrayList<>();
		for (long[] en : l.log)
		{
			if (en.length >= 5 && en[4] == idx)
			{
				mine.add(en);
			}
		}
		return aggregate(mine, 0, n);
	}

	/** Spot name -> {kills/h, gp/h, xp/h} for the spots of a task you have played enough at. */
	public Map<String, double[]> ownRates(String key)
	{
		Map<String, double[]> out = new LinkedHashMap<>();
		TaskStats st = key == null ? null : (current != null && key.equals(current.getKey()) ? snapshot() : statsFor(key));
		if (st == null || st.getSpots() == null)
		{
			return out;
		}
		for (Map.Entry<String, TaskStats.SpotStats> e : st.getSpots().entrySet())
		{
			if (e.getValue().hasRate())
			{
				out.put(e.getKey(), new double[]{e.getValue().killsPerHour(), e.getValue().gpPerHour(), e.getValue().xpPerHour()});
			}
		}
		return out;
	}

	private static List<LootItem> aggregate(List<long[]> log, long sinceTime, int n)
	{
		Map<Integer, long[]> agg = new LinkedHashMap<>();
		for (long[] en : log)
		{
			if (en.length >= 4 && en[3] > sinceTime)
			{
				long[] t = agg.computeIfAbsent((int) en[0], k -> new long[2]);
				t[0] += en[1];
				t[1] += en[2];
			}
		}
		List<LootItem> items = new ArrayList<>();
		for (Map.Entry<Integer, long[]> en : agg.entrySet())
		{
			items.add(new LootItem(en.getKey(), en.getValue()[0], en.getValue()[1]));
		}
		items.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
		return items.size() > n ? new ArrayList<>(items.subList(0, n)) : items;
	}

	public synchronized LootSummary lootSummary()
	{
		Ledger l = ledger();
		long[] mark = l.marks.get(Skill.SLAYER.name());
		List<LevelRecord> slayer = new ArrayList<>();
		for (int i = l.levels.size() - 1; i >= 0; i--)
		{
			LevelRecord r = l.levels.get(i);
			if (Skill.SLAYER.name().equals(r.skill))
			{
				slayer.add(r);
			}
		}
		Map<Integer, String> names = new HashMap<>();
		for (Map.Entry<String, String> en : l.names.entrySet())
		{
			try
			{
				names.put(Integer.parseInt(en.getKey()), en.getValue());
			}
			catch (NumberFormatException ignored)
			{
				// skip
			}
		}
		return new LootSummary(slayerXp, mark != null, mark == null ? 0 : mark[3],
			mark == null ? 0 : l.kills - mark[0], mark == null ? 0 : l.activeMs - mark[1], mark == null ? 0 : l.lootValue - mark[2],
			mark == null ? new ArrayList<>() : aggregate(l, mark[3], 15),
			mark == null ? 0 : sumAfter(l.missedLog, mark[3]), mark == null ? new ArrayList<>() : aggregate(l.missedLog, mark[3], 10),
			l.kills, l.activeMs, l.lootValue, aggregate(l, 0, 15), l.missedValue, aggregate(l.missedLog, 0, 10), slayer, names,
			l.skipPoints, l.blockPoints, l.otherPoints, l.skips, l.blocks);
	}

	private synchronized Ledger ledger()
	{
		String profile = store.profile();
		if (ledger != null && !ledger.profile.equals(profile))
		{
			// read for another account, which was saved when it left the game: never this account's
			ledger = null;
		}
		if (ledger == null)
		{
			if (profile == null)
			{
				// no account yet (login screen): hand out a scratch ledger and never cache or save it,
				// or the real one would be overwritten with nothing after login
				return new Ledger();
			}
			Ledger l;
			try
			{
				String json = store.get(profile, LEDGER_KEY);
				l = json == null ? null : gson.fromJson(json, Ledger.class);
			}
			catch (RuntimeException e)
			{
				// a scratch ledger that is never cached, so the stored one is never saved over
				log.warn("Slayer Suite: the loot ledger could not be read; it is left as it is", e);
				return new Ledger();
			}
			ledger = new Ledger();
			try
			{
				if (l != null)
				{
					if (l.log == null)
					{
						l.log = new ArrayList<>();
					}
					if (l.marks == null)
					{
						l.marks = new HashMap<>();
					}
					if (l.levels == null)
					{
						l.levels = new ArrayList<>();
					}
					if (l.names == null)
					{
						l.names = new HashMap<>();
					}
					if (l.days == null)
					{
						l.days = new HashMap<>();
					}
					if (l.missedLog == null)
					{
						l.missedLog = new ArrayList<>();
					}
					if (l.taskKeys == null)
					{
						l.taskKeys = new ArrayList<>();
					}
					ledger = l;
				}
			}
			catch (RuntimeException ignored)
			{
				// start fresh
			}
			ledger.profile = profile;
		}
		return ledger;
	}

	private synchronized void dropLedger()
	{
		ledger = null;
	}

	/**
	 * Stores the ledger under the profile it was read for, never under the one in use now. It is turned
	 * into text under the lock and written after it: the write tells every plugin of the change, and one
	 * that waits there for the Swing thread would stop the client if the side panel were waiting for this
	 * lock. Never call it with the lock held. Two saves from two threads can land in either order; only
	 * the client thread changes the ledger, and its next save puts the newest state back.
	 */
	private void saveLedger()
	{
		String profile;
		String json;
		synchronized (this)
		{
			if (ledger == null)
			{
				return;
			}
			profile = ledger.profile;
			try
			{
				json = gson.toJson(ledger);
			}
			catch (RuntimeException e)
			{
				return;
			}
		}
		try
		{
			store.set(profile, LEDGER_KEY, json);
		}
		catch (RuntimeException ignored)
		{
			// config unavailable
		}
	}

	/** The card for a level-up: everything slain and picked up since that skill's previous level. */
	private void levelUp(Skill skill, int level, boolean test)
	{
		LevelReached event;
		synchronized (this)
		{
			event = buildLevelUp(skill, level, test);
		}
		if (!test)
		{
			saveLedger();
		}
		eventBus.post(event);
	}

	private LevelReached buildLevelUp(Skill skill, int level, boolean test)
	{
		Ledger l = ledger();
		long[] mark = l.marks.get(skill.name());
		long now = System.currentTimeMillis();
		long kills;
		long active;
		long value;
		long missedValue;
		List<LootItem> items;
		List<LootItem> missed;
		boolean first = mark == null;
		if (test)
		{
			kills = assignmentKills > 0 ? assignmentKills : 120;
			active = assignmentMs > 60_000L ? assignmentMs : 95 * 60_000L;
			value = assignmentGp > 0 ? assignmentGp : 410_000L;
			items = topLoot(8);
			missed = topMissed(6);
			missedValue = 0;
			for (LootItem li : missed)
			{
				missedValue += li.getValue();
			}
			first = false;
		}
		else if (first)
		{
			kills = active = value = missedValue = 0;
			items = new ArrayList<>();
			missed = new ArrayList<>();
		}
		else
		{
			kills = l.kills - mark[0];
			active = l.activeMs - mark[1];
			value = l.lootValue - mark[2];
			items = aggregate(l, mark[3], 8);
			missedValue = sumAfter(l.missedLog, mark[3]);
			missed = aggregate(l.missedLog, mark[3], 6);
		}
		long xpToNext = 0;
		if (level < Experience.MAX_REAL_LEVEL && client.getGameState() == GameState.LOGGED_IN)
		{
			xpToNext = Math.max(0, Experience.getXpForLevel(level + 1) - client.getSkillExperience(skill));
		}
		if (!test)
		{
			LevelRecord rec = new LevelRecord();
			rec.skill = skill.name();
			rec.level = level;
			rec.at = now;
			rec.kills = kills;
			rec.activeMs = active;
			rec.lootValue = value;
			for (LootItem li : first ? new ArrayList<LootItem>() : aggregate(l, mark[3], 15))
			{
				rec.items.add(new long[]{li.getId(), li.getQuantity(), li.getValue()});
			}
			rec.missedValue = missedValue;
			for (LootItem li : first ? new ArrayList<LootItem>() : aggregate(l.missedLog, mark[3], 10))
			{
				rec.missed.add(new long[]{li.getId(), li.getQuantity(), li.getValue()});
			}
			l.levels.add(rec);
			if (l.levels.size() > LEVELS_CAP)
			{
				l.levels.subList(0, l.levels.size() - LEVELS_CAP).clear();
			}
			l.marks.put(skill.name(), new long[]{l.kills, l.activeMs, l.lootValue, now});
		}
		return new LevelReached(skill, level, first, kills, active, value, xpToNext, items, missedValue, missed, test);
	}

	/** With no Slayer mark yet, counting for "this level" starts now rather than at the next level-up. */
	private void seedSlayerMark()
	{
		if (store.profile() == null)
		{
			return;
		}
		synchronized (this)
		{
			Ledger l = ledger();
			if (l.marks.containsKey(Skill.SLAYER.name()))
			{
				return;
			}
			l.marks.put(Skill.SLAYER.name(), new long[]{l.kills, l.activeMs, l.lootValue, System.currentTimeMillis()});
		}
		saveLedger();
	}

	/** The ::ss level command and the panel button: a Slayer level-up card with sample numbers. */
	public void testLevelUp()
	{
		int lvl = client.getGameState() == GameState.LOGGED_IN ? client.getRealSkillLevel(Skill.SLAYER) : 80;
		levelUp(Skill.SLAYER, Math.min(99, lvl + 1), true);
	}

	/** One picked-up drop line for the completion card. */
	@lombok.Value
	public static class LootItem
	{
		int id;
		long quantity;
		long value;
	}

	/** The most valuable picked-up drops of this assignment, best first. */
	public List<LootItem> topLoot(int n)
	{
		List<LootItem> out = new ArrayList<>();
		synchronized (assignmentItems)
		{
			for (Map.Entry<Integer, long[]> e : assignmentItems.entrySet())
			{
				out.add(new LootItem(e.getKey(), e.getValue()[0], e.getValue()[1]));
			}
		}
		out.sort((a, b) -> Long.compare(b.getValue(), a.getValue()) != 0 ? Long.compare(b.getValue(), a.getValue()) : Long.compare(b.getQuantity(), a.getQuantity()));
		return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
	}

	/** The most valuable drops of this assignment that were left on the floor, best first. */
	public List<LootItem> topMissed(int n)
	{
		List<LootItem> out = new ArrayList<>();
		synchronized (assignmentItems)
		{
			for (Map.Entry<Integer, long[]> e : assignmentMissed.entrySet())
			{
				out.add(new LootItem(e.getKey(), e.getValue()[0], e.getValue()[1]));
			}
		}
		out.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
		return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
	}

	/** Value of everything this assignment's task kills dropped that was never picked up. */
	public long getAssignmentMissedValue()
	{
		long v = 0;
		synchronized (assignmentItems)
		{
			for (long[] t : assignmentMissed.values())
			{
				v += t[1];
			}
		}
		return v;
	}

	private void clearLoot()
	{
		synchronized (assignmentItems)
		{
			assignmentItems.clear();
			assignmentMissed.clear();
		}
		// drops from the last task may still be on the floor; they keep their task and match on pickup
	}

	/** Pending drops past their window: the task counted the kill, nothing reached the inventory, so they were left behind. */
	private synchronized void expirePending(long t)
	{
		List<PickupMatcher.Pending> gone = new ArrayList<>();
		PickupMatcher.expire(pending, t, PICKUP_WINDOW_MS, gone);
		if (gone.isEmpty())
		{
			return;
		}
		Ledger l = ledger();
		int cur = taskIndex(l);
		for (PickupMatcher.Pending pd : gone)
		{
			long value = pd.quantity * pd.priceEach;
			int task = pd.task >= 0 ? pd.task : cur;
			if (task == cur && cur >= 0)
			{
				synchronized (assignmentItems)
				{
					long[] tally = assignmentMissed.computeIfAbsent(pd.id, k -> new long[2]);
					tally[0] += pd.quantity;
					tally[1] += value;
				}
			}
			l.missedValue += value;
			l.missedLog.add(new long[]{pd.id, pd.quantity, value, t, task});
			if (l.missedLog.size() > LOG_CAP)
			{
				l.missedLog.subList(0, l.missedLog.size() - LOG_CAP).clear();
			}
			dirty = true;
		}
	}

	/** Records a drop as picked up. */
	private synchronized void takeLoot(int id, long quantity, long value, long t)
	{
		takeLoot(id, quantity, value, t, -1);
	}

	/** Credits a pickup to the task the drop came from (task = ledger index), or to the current task when unknown. */
	private synchronized void takeLoot(int id, long quantity, long value, long t, int task)
	{
		Ledger l = ledger();
		int cur = taskIndex(l);
		if (task < 0)
		{
			task = cur;
		}
		boolean ours = task == cur && cur >= 0;
		if (ours)
		{
			synchronized (assignmentItems)
			{
				long[] tally = assignmentItems.computeIfAbsent(id, k -> new long[2]);
				tally[0] += quantity;
				tally[1] += value;
			}
		}
		l.lootValue += value;
		long[] day = today(l);
		day[3] += value;
		if (value > day[6])
		{
			day[5] = id;
			day[6] = value;
		}
		l.log.add(new long[]{id, quantity, value, t, task});
		com.slayersuite.data.LocationRecord here = tracker.getCurrentLocation();
		if (ours && current != null && here != null)
		{
			current.spot(here.getName()).loot += value;
		}
		if (l.log.size() > LOG_CAP)
		{
			l.log.subList(0, l.log.size() - LOG_CAP).clear();
		}
		dirty = true;
	}

	/** Spots once named "Place ()" by a wiki floor template are folded into "Place". */
	private static void mergeEmptyBracketSpots(TaskStats s)
	{
		if (s.getSpots() == null || s.getSpots().isEmpty())
		{
			return;
		}
		List<String> old = new ArrayList<>();
		for (String name : s.getSpots().keySet())
		{
			if (name != null && name.endsWith(" ()"))
			{
				old.add(name);
			}
		}
		for (String name : old)
		{
			TaskStats.SpotStats from = s.getSpots().remove(name);
			TaskStats.SpotStats into = s.spot(name.substring(0, name.length() - 3));
			into.kills += from.kills;
			into.activeMs += from.activeMs;
			into.xp += from.xp;
			into.loot += from.loot;
		}
	}

	private void saveAssignment()
	{
		writeAssignment();
		saveLedger();
	}

	/**
	 * Stores the assignment's totals beside the task's stats: under the profile those were read for.
	 * An assignment that is over is taken out of what is stored instead.
	 */
	private void writeAssignment()
	{
		TaskStats c = current;
		String profile = c == null ? null : c.getProfile();
		if (profile == null)
		{
			return;
		}
		Assignment a = new Assignment();
		a.key = c.getKey();
		a.kills = assignmentKills;
		a.xp = assignmentXp;
		a.gp = assignmentGp;
		a.ms = assignmentMs;
		a.idleMs = assignmentIdleMs;
		a.awayMs = assignmentAwayMs;
		a.items = new ArrayList<>();
		a.missed = new ArrayList<>();
		synchronized (assignmentItems)
		{
			for (Map.Entry<Integer, long[]> e : assignmentItems.entrySet())
			{
				a.items.add(new long[]{e.getKey(), e.getValue()[0], e.getValue()[1]});
			}
			for (Map.Entry<Integer, long[]> e : assignmentMissed.entrySet())
			{
				a.missed.add(new long[]{e.getKey(), e.getValue()[0], e.getValue()[1]});
			}
		}
		a.savedAt = System.currentTimeMillis();
		try
		{
			List<Assignment> list = savedAfter(loadAssignments(profile).values(), a, assignmentOver, ASSIGNS_KEPT);
			store.set(profile, ASSIGNS_KEY, gson.toJson(list.toArray(new Assignment[0])));
		}
		catch (RuntimeException ignored)
		{
			// config unavailable
		}
	}

	/** Continue the assignment's totals after a relog when the saved ones belong to this task. */
	private void restoreAssignment(String profile, String key)
	{
		assignmentKills = assignmentXp = assignmentGp = assignmentMs = assignmentIdleMs = assignmentAwayMs = 0;
		assignmentOver = false;
		clearLoot();
		try
		{
			Assignment a = key == null ? null : loadAssignments(profile).get(key);
			if (a != null)
			{
				assignmentKills = a.kills;
				assignmentXp = a.xp;
				assignmentGp = a.gp;
				assignmentMs = a.ms;
				assignmentIdleMs = a.idleMs;
				assignmentAwayMs = a.awayMs;
				if (a.items != null)
				{
					synchronized (assignmentItems)
					{
						for (long[] it : a.items)
						{
							if (it != null && it.length == 3)
							{
								assignmentItems.put((int) it[0], new long[]{it[1], it[2]});
							}
						}
					}
				}
				if (a.missed != null)
				{
					synchronized (assignmentItems)
					{
						for (long[] it : a.missed)
						{
							if (it != null && it.length == 3)
							{
								assignmentMissed.put((int) it[0], new long[]{it[1], it[2]});
							}
						}
					}
				}
			}
		}
		catch (RuntimeException ignored)
		{
			// start from zero
		}
	}

	@Subscribe
	public void onAssignmentStarted(AssignmentStarted e)
	{
		assignmentKills = assignmentXp = assignmentGp = assignmentMs = assignmentIdleMs = assignmentAwayMs = 0;
		assignmentOver = false;
		clearLoot();
		if (current != null)
		{
			current.setTasksStarted(current.getTasksStarted() + 1);
			dirty = true;
		}
		saveAssignment();
	}

	/** The task is over or replaced: its stats and assignment are saved and the session starts from nothing. */
	void flushCurrent()
	{
		if (current == null)
		{
			return;
		}
		TaskStats merged = snapshot();
		save(merged);
		saveAssignment();
		current = null;
		sessionKills = sessionActiveMs = sessionXp = sessionGp = 0;
		lastKillAt = 0;
	}

	/** Starts measuring a task: its stored stats and, when one is saved, the totals of its running assignment. */
	void open(String profile, String key, String name)
	{
		current = load(profile, key);
		current.setName(name);
		restoreAssignment(profile, key);
		dirty = true;
	}

	// ---------------------------------------------------------------- events

	@Subscribe
	public void onTaskChanged(TaskChanged e)
	{
		if (!config.historyEnabled())
		{
			return;
		}
		flushCurrent();
		advice = null;
		if (e.getNewName() == null)
		{
			tracker.setPriorKph(0);
			return;
		}
		TaskRecord rec = tracker.getRecord();
		open(store.profile(), keyFor(e.getNewName(), rec), rec != null ? rec.title() : AlertEngine.pretty(e.getNewName()));
		lastSlayerXp = client.getGameState() == GameState.LOGGED_IN ? client.getSkillExperience(Skill.SLAYER) : -1;
		tracker.setPriorKph(current.killsPerHour());
		advice = computeAdvice(current);
		if (config.historyChat() && client.getGameState() == GameState.LOGGED_IN)
		{
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "<col=00a0ff>Slayer Suite:</col> " + current.getName() + ". " + summary(current) + (advice != null ? " " + advice : ""), null);
		}
	}

	@Subscribe
	public void onTaskFinished(TaskFinished e)
	{
		if (e.isTest())
		{
			return;
		}
		if (current != null)
		{
			current.setTasksFinished(current.getTasksFinished() + 1);
			synchronized (this)
			{
				today(ledger())[4]++;
			}
			if (e.getPoints() > 0)
			{
				current.setPoints(current.getPoints() + e.getPoints());
				current.setPointSamples(current.getPointSamples() + 1);
			}
			dirty = true;
			long runMs = Math.max(assignmentMs, sessionActiveMs);
			long runKills = Math.max(assignmentKills, sessionKills);
			if (runKills >= 20 && runMs >= 120_000L)
			{
				double kph = runKills * 3_600_000.0 / runMs;
				if (kph > current.getBestKph())
				{
					current.setBestKph(kph);
					current.setBestMs(runMs);
					current.setBestIdleMs(assignmentIdleMs);
					current.setBestAwayMs(assignmentAwayMs);
				}
				if (trip.get().getBallsUsed() > 0)
				{
					current.setCannonKph(TripMath.ema(current.getCannonKph(), kph, 0.5));
				}
				else
				{
					current.setPlainKph(TripMath.ema(current.getPlainKph(), kph, 0.5));
				}
			}
			StringBuilder r = new StringBuilder(current.getName() == null ? AlertEngine.pretty(e.getName()) : current.getName());
			r.append(": ").append(Math.max(assignmentKills, sessionKills)).append(" kills");
			long ms = Math.max(assignmentMs, sessionActiveMs);
			if (ms > 60_000L)
			{
				r.append(" in ").append(TaskTracker.formatDuration(ms));
			}
			long xp = Math.max(assignmentXp, sessionXp);
			long gp = Math.max(assignmentGp, sessionGp);
			if (xp > 0)
			{
				r.append(", ").append(TripMath.formatK(xp)).append(" xp");
			}
			if (gp > 0)
			{
				r.append(", ").append(TripMath.formatK(gp)).append(" gp");
			}
			List<LootItem> best = topLoot(1);
			if (!best.isEmpty())
			{
				String name = ledger().names.get(String.valueOf(best.get(0).getId()));
				if (name != null)
				{
					r.append(" (best drop ").append(name).append(", ").append(TripMath.formatK(best.get(0).getValue())).append(")");
				}
			}
			if (e.getPoints() > 0)
			{
				r.append(", +").append(e.getPoints()).append(" pts");
			}
			if (e.getStreak() > 0)
			{
				r.append(", streak ").append(e.getStreak());
			}
			String diag = assignmentDiagnostics();
			if (!diag.isEmpty())
			{
				r.append(". ").append(diag);
			}
			lastReport = r.toString();
			// the totals stay in memory for the card; the saved copy goes now and is not written again
			assignmentOver = true;
			writeAssignment();
		}
	}

	@Subscribe
	public void onSuperiorSpawned(com.slayersuite.task.SuperiorSpawned e)
	{
		if (current != null && !e.isTest())
		{
			current.setSuperiors(current.getSuperiors() + 1);
			dirty = true;
		}
	}

	@Subscribe
	public void onPointsSpent(PointsSpent e)
	{
		synchronized (this)
		{
			Ledger l = ledger();
			switch (e.getKind())
			{
				case SKIP:
					l.skipPoints += e.getAmount();
					l.skips++;
					break;
				case BLOCK:
					l.blockPoints += e.getAmount();
					l.blocks++;
					break;
				default:
					l.otherPoints += e.getAmount();
			}
		}
		saveLedger();
		if (e.getKind() != PointsSpent.Kind.OTHER && current != null && e.getTaskName() != null)
		{
			if (e.getKind() == PointsSpent.Kind.SKIP)
			{
				current.setSkips(current.getSkips() + 1);
			}
			else
			{
				current.setBlocks(current.getBlocks() + 1);
			}
			current.setPointsSpent(current.getPointsSpent() + e.getAmount());
			dirty = true;
			// paid away: the task change that follows takes its saved totals out
			assignmentOver = true;
		}
		if (config.historyChat() && client.getGameState() == GameState.LOGGED_IN)
		{
			String what = e.getKind() == PointsSpent.Kind.SKIP ? "Skipped " + AlertEngine.pretty(e.getTaskName())
				: e.getKind() == PointsSpent.Kind.BLOCK ? "Blocked " + AlertEngine.pretty(e.getTaskName()) : "Spent at the Slayer shop";
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "<col=00a0ff>Slayer Suite:</col> " + what + ": -" + e.getAmount() + " points, " + String.format("%,d", e.getBalance()) + " left.", null);
		}
	}

	@Subscribe
	public void onTaskStored(TaskStored e)
	{
		if (config.historyChat() && client.getGameState() == GameState.LOGGED_IN)
		{
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "<col=00a0ff>Slayer Suite:</col> " + AlertEngine.pretty(e.getName()) + " stored with " + e.getRemaining() + " left; its kills, xp and loot are kept for when you take it back.", null);
		}
	}

	@Subscribe
	public void onKillCounted(KillCounted e)
	{
		if (current == null)
		{
			return;
		}
		if (e.getRemaining() > 0)
		{
			// a kill with more to go: the assignment runs on, whatever said it was over
			assignmentOver = false;
		}
		long now = System.currentTimeMillis();
		if (lastKillAt > 0 && now - lastKillAt < BREAK_GAP_MS)
		{
			sessionActiveMs += now - lastKillAt;
		}
		com.slayersuite.data.LocationRecord here = tracker.getCurrentLocation();
		TaskStats.SpotStats spot;
		synchronized (this)
		{
			spot = here == null ? null : current.spot(here.getName());
		}
		if (spot != null)
		{
			spot.kills += e.getDelta();
		}
		if (lastKillAt > 0 && now - lastKillAt < BREAK_GAP_MS)
		{
			long gap = now - lastKillAt;
			assignmentMs += gap;
			if (spot != null)
			{
				spot.activeMs += gap;
			}
			if (gap >= IDLE_GAP_MS)
			{
				if (tracker.getCurrentLocation() != null)
				{
					assignmentIdleMs += gap;
				}
				else
				{
					assignmentAwayMs += gap;
				}
			}
			synchronized (this)
			{
				ledger().activeMs += gap;
				today(ledger())[1] += gap;
			}
		}
		lastKillAt = now;
		lastKillCountedAt = now;
		for (PickupMatcher.Pending pd : pending)
		{
			if (!pd.killConfirmed && now - pd.at <= KILL_MATCH_MS)
			{
				pd.killConfirmed = true;
			}
		}
		sessionKills += e.getDelta();
		assignmentKills += e.getDelta();
		synchronized (this)
		{
			ledger().kills += e.getDelta();
			today(ledger())[0] += e.getDelta();
		}
		dirty = true;
		if (sessionKills >= 3)
		{
			advice = null;
		}
	}

	@Subscribe
	public void onStatChanged(StatChanged e)
	{
		Integer prev = levels.put(e.getSkill(), e.getLevel());
		if (prev != null && e.getLevel() > prev && client.getGameState() == GameState.LOGGED_IN)
		{
			levelUp(e.getSkill(), e.getLevel(), false);
		}
		else if (prev == null && e.getSkill() == Skill.SLAYER && client.getGameState() == GameState.LOGGED_IN)
		{
			seedSlayerMark();
		}
		if (e.getSkill() != Skill.SLAYER)
		{
			return;
		}
		int xp = e.getXp();
		slayerXp = xp;
		if (current != null && lastSlayerXp >= 0 && xp > lastSlayerXp)
		{
			sessionXp += xp - lastSlayerXp;
			synchronized (this)
			{
				today(ledger())[2] += xp - lastSlayerXp;
			}
			assignmentXp += xp - lastSlayerXp;
			com.slayersuite.data.LocationRecord here = tracker.getCurrentLocation();
			if (here != null)
			{
				synchronized (this)
				{
					current.spot(here.getName()).xp += xp - lastSlayerXp;
				}
			}
			dirty = true;
		}
		lastSlayerXp = xp;
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived e)
	{
		if (current == null)
		{
			return;
		}
		NPC npc = e.getNpc();
		if (npc == null || !guard.isTaskTarget(npc))
		{
			return;
		}
		long gp = 0;
		long now = System.currentTimeMillis();
		WorldPoint where = npc.getWorldLocation();
		boolean killConfirmed = now - lastKillCountedAt <= KILL_MATCH_MS;
		TaskRecord rec = tracker.getRecord();
		String monsterKey = monsterKeyFor(rec, npc.getName());
		if (monsterKey != null)
		{
			synchronized (this)
			{
				current.monsterKill(monsterKey);
			}
		}
		for (ItemStack s : e.getItems())
		{
			int id = itemManager.canonicalize(s.getId());
			long price = id == ItemID.COINS ? 1 : itemManager.getItemPrice(id);
			gp += price * s.getQuantity();
			// counted as loot only once it reaches the inventory, near where the monster died, and
			// only if the task's kill counter moved for this death (see onItemContainerChanged)
			PickupMatcher.Pending pd = new PickupMatcher.Pending(id, s.getQuantity(), price, now,
				where == null ? -1 : where.getX(), where == null ? -1 : where.getY(), where == null ? -1 : where.getPlane(), killConfirmed);
			pd.rawId = s.getId();
			pd.windowMs = tradeable(id) ? PICKUP_WINDOW_TRADEABLE_MS : PICKUP_WINDOW_MS;
			String name;
			synchronized (this)
			{
				// the panel reads these maps on its own thread
				Ledger l = ledger();
				pd.task = taskIndex(l);
				name = l.names.get(String.valueOf(id));
				if (name == null)
				{
					try
					{
						name = itemManager.getItemComposition(id).getName();
						l.names.put(String.valueOf(id), name);
					}
					catch (RuntimeException ignored)
					{
						// name unknown
					}
				}
			}
			markRareDrop(rec, name, now);
			// a carried herb sack or seed box swallows these on pickup without touching the inventory
			if (name != null)
			{
				String n = name.toLowerCase(Locale.ROOT);
				boolean herbSack = inventory.containsKey(ItemID.SLAYER_HERB_SACK) || inventory.containsKey(ItemID.SLAYER_HERB_SACK_OPEN);
				boolean seedBox = inventory.containsKey(ItemID.SEED_BOX) || inventory.containsKey(ItemID.SEED_BOX_OPEN);
				pd.autoStored = (herbSack && n.startsWith("grimy ")) || (seedBox && n.endsWith(" seed"));
			}
			pending.add(pd);
		}
		sessionGp += gp;
		assignmentGp += gp;
		dirty = true;
	}

	/** The dataset name of the monster an NPC stands for, or its own name; null without a name. */
	private static String monsterKeyFor(TaskRecord rec, String npcName)
	{
		if (npcName == null || npcName.isEmpty())
		{
			return null;
		}
		MonsterRecord m = rec == null ? null : rec.monsterNamed(npcName);
		return m != null && m.getName() != null ? m.getName() : npcName;
	}

	/** Remembers a rare drop of this task the moment it hits the floor, with your kill count of the monsters that drop it. */
	private void markRareDrop(TaskRecord rec, String name, long now)
	{
		if (rec == null || name == null || current == null)
		{
			return;
		}
		String k = ItemNames.key(name);
		for (DropRecord d : rec.rareDrops())
		{
			if (ItemNames.key(d.getName()).equals(k))
			{
				synchronized (this)
				{
					long[] m = current.drop(d.getName());
					m[0]++;
					m[1] = killsOf(current, d);
					m[2] = now;
				}
				dirty = true;
				return;
			}
		}
	}

	/** Your kills on this task of the monsters that drop an item. */
	private static long killsOf(TaskStats s, DropRecord d)
	{
		long n = 0;
		for (String mon : d.getFrom())
		{
			n += s.monsterKills(mon);
		}
		return n;
	}

	/** One rare drop of the current task with your own numbers behind it. */
	@lombok.Value
	public static class DryOdds
	{
		String name;
		String rarity;
		double p;
		long seen;
		/** Kills of the monsters that drop it since you last saw it (all your kills when never). */
		long killsSince;
		long lastAt;

		/** The chance you would have had at least one by now, over the kills since the last. */
		public double chanceByNow()
		{
			return DropRecord.chanceBy(p, killsSince);
		}

		public long expectedEvery()
		{
			return p > 0 ? Math.round(1 / p) : 0;
		}
	}

	/** The current task's rare drops at maxP or rarer, rarest first, from the monsters you have been killing on it (the main one before any kill), at most max rows. */
	public List<DryOdds> dryOdds(int max, double maxP)
	{
		TaskRecord rec = tracker.getRecord();
		if (rec == null || max <= 0)
		{
			return java.util.Collections.emptyList();
		}
		TaskStats s = current;
		int master = tracker.currentMasterId();
		com.slayersuite.data.LocationRecord here = tracker.getCurrentLocation();
		String place = here == null ? null : here.getName();
		boolean anyKills = s != null && s.anyMonsterKills();
		MonsterRecord primary = rec.primaryMonster();
		String primaryKey = primary == null ? null : primary.getName();
		List<DryOdds> out = new ArrayList<>();
		for (DropRecord d : rec.rareDrops())
		{
			if (d.probability() > maxP || !d.appliesTo(master, place))
			{
				continue;
			}
			boolean relevant = false;
			for (String mon : d.getFrom())
			{
				if (anyKills ? s.monsterKills(mon) > 0 : mon.equals(primaryKey))
				{
					relevant = true;
					break;
				}
			}
			if (!relevant)
			{
				continue;
			}
			long[] m = s == null ? null : s.dropMark(d.getName());
			long kills = s == null ? 0 : killsOf(s, d);
			long seen = m == null ? 0 : m[0];
			long since = m == null ? kills : Math.max(0, kills - m[1]);
			out.add(new DryOdds(d.getName(), d.shownRarity(), d.probability(), seen, since, m == null ? 0 : m[2]));
			if (out.size() >= max)
			{
				break;
			}
		}
		return out;
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded e)
	{
		if (e.getGroupId() == InterfaceID.BANKMAIN || e.getGroupId() == InterfaceID.BANK_DEPOSITBOX)
		{
			bankOpen = true;
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed e)
	{
		if (e.getGroupId() == InterfaceID.BANKMAIN || e.getGroupId() == InterfaceID.BANK_DEPOSITBOX)
		{
			bankOpen = false;
		}
	}

	/** Inventory gains that match a recent drop from a task monster become picked-up loot. */
	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		if (e.getContainerId() != InventoryID.INV)
		{
			return;
		}
		ItemContainer inv = e.getItemContainer();
		Map<Integer, Integer> now = new HashMap<>();
		if (inv != null)
		{
			for (Item it : inv.getItems())
			{
				if (it != null && it.getId() > 0 && it.getQuantity() > 0)
				{
					now.merge(itemManager.canonicalize(it.getId()), it.getQuantity(), Integer::sum);
				}
			}
		}
		Map<Integer, Integer> before = inventory;
		inventory = now;
		long t = System.currentTimeMillis();
		expirePending(t);
		if (bankOpen || pending.isEmpty())
		{
			return;
		}
		WorldPoint me = client.getLocalPlayer() == null ? null : client.getLocalPlayer().getWorldLocation();
		int px = me == null ? -1 : me.getX();
		int py = me == null ? -1 : me.getY();
		int pplane = me == null ? -1 : me.getPlane();
		// the last task's drops still on the floor match too: a drop is credited to the task it came from
		for (long[] take : PickupMatcher.match(before, now, pending, t, PICKUP_WINDOW_MS, px, py, pplane, PICKUP_TILES))
		{
			takeLoot((int) take[0], take[1], take[2], t, (int) take[3]);
		}
	}

	private boolean tradeable(int id)
	{
		try
		{
			return itemManager.getItemComposition(id).isTradeable();
		}
		catch (RuntimeException e)
		{
			return false;
		}
	}

	/** Each tick: retire drops past their window, and credit herb sack / seed box pickups when you stand on the drop. */
	private void tickPending()
	{
		if (pending.isEmpty())
		{
			floorValue = 0;
			floorSoonestAt = 0;
			return;
		}
		long t = System.currentTimeMillis();
		expirePending(t);
		refreshFloor();
		WorldPoint me = client.getLocalPlayer() == null ? null : client.getLocalPlayer().getWorldLocation();
		if (me == null)
		{
			return;
		}
		for (Iterator<PickupMatcher.Pending> it = pending.iterator(); it.hasNext(); )
		{
			PickupMatcher.Pending pd = it.next();
			if (pd.autoStored && pd.killConfirmed && pd.x >= 0 && pd.near(me.getX(), me.getY(), me.getPlane(), 0))
			{
				takeLoot(pd.id, pd.quantity, pd.quantity * pd.priceEach, t, pd.task);
				it.remove();
			}
		}
	}

	/** Value of your marked drops still on the floor, and when the first of them vanishes; refreshed each tick, safe from Swing. */
	@Getter
	private volatile long floorValue;
	@Getter
	private volatile long floorSoonestAt;
	/** Value of the drop(s) that vanish first. */
	@Getter
	private volatile long floorSoonestValue;
	/** An always-marked drop among those that vanish first, by name; null when there is none. Most are worth nothing in gp. */
	@Getter
	private volatile String floorSoonestName;
	/** An always-marked drop of yours on the floor, by name; null when there is none. */
	@Getter
	private volatile String floorMarkedName;
	private final MarkedDrops.Memo alwaysMarked = new MarkedDrops.Memo();

	private String floorItemName(int id)
	{
		try
		{
			return itemManager.getItemComposition(id).getName();
		}
		catch (RuntimeException e)
		{
			return "";
		}
	}

	private void refreshFloor()
	{
		long value = 0;
		long soonest = Long.MAX_VALUE;
		long soonValue = 0;
		long min = config.floorLootMin();
		String list = config.floorLootAlways();
		String soonName = null;
		String anyName = null;
		long now = System.currentTimeMillis();
		WorldView wv = client.getTopLevelWorldView();
		Tile[][][] tiles = wv == null || wv.getScene() == null ? null : wv.getScene().getTiles();
		for (long[] d : floorDrops())
		{
			if (d[6] <= now)
			{
				continue;
			}
			// a drop on the always-mark list counts whatever it is worth: a shard or a totem piece has no price
			boolean always = alwaysMarked.listed(list, (int) d[3], this::floorItemName);
			if (d[5] < min && !always)
			{
				continue;
			}
			// a drop whose tile is loaded but holds no such item is gone: taken by someone, or vanished
			if (tiles != null && LocalPoint.fromWorld(wv, (int) d[0], (int) d[1]) != null
				&& FloorLootOverlay.locate(wv, tiles, (int) d[0], (int) d[1], (int) d[2], (int) d[7]) == null)
			{
				continue;
			}
			value += d[5];
			String name = always ? floorItemName((int) d[3]) : null;
			if (name != null && name.isEmpty())
			{
				name = null;
			}
			if (anyName == null)
			{
				anyName = name;
			}
			if (d[6] < soonest)
			{
				soonest = d[6];
				soonValue = d[5];
				soonName = name;
			}
			else if (d[6] == soonest)
			{
				soonValue += d[5];
				if (soonName == null)
				{
					soonName = name;
				}
			}
		}
		floorSoonestName = soonName;
		floorMarkedName = anyName;
		floorValue = value;
		floorSoonestAt = soonest == Long.MAX_VALUE ? 0 : soonest;
		floorSoonestValue = soonest == Long.MAX_VALUE ? 0 : soonValue;
	}

	/** Your drops still lying where they fell: {x, y, plane, item id, quantity, value, vanishes at (ms)}. Client thread. */
	public List<long[]> floorDrops()
	{
		List<long[]> out = new ArrayList<>();
		for (PickupMatcher.Pending pd : pending)
		{
			if (pd.x < 0 || pd.autoStored || pd.quantity <= 0)
			{
				continue;
			}
			long window = pd.windowMs > 0 ? pd.windowMs : PICKUP_WINDOW_MS;
			out.add(new long[]{pd.x, pd.y, pd.plane, pd.id, pd.quantity, pd.quantity * pd.priceEach, pd.at + FloorLootMath.vanishAfter(window), pd.rawId >= 0 ? pd.rawId : pd.id});
		}
		return out;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (login.arrived(e.getGameState()))
		{
			// a login or hop sends the xp again; a scene load does not, and the next drop must still count
			lastSlayerXp = -1;
		}
		else if (e.getGameState() == GameState.LOGIN_SCREEN || e.getGameState() == GameState.HOPPING)
		{
			// The account is leaving the game: what it measured is saved now. The task and its totals stay
			// in memory for when the same account comes back; another account clears them (below).
			flush();
			dropLedger();
			levels.clear();
			slayerXp = -1;
			inventory = new HashMap<>();
			pending.clear();
			lastKillAt = 0;
		}
	}

	/**
	 * Another account logged in, or this one moved to a world that keeps its own profile. Everything in
	 * memory was read for the last profile and was saved when it left the game. None of it may be counted
	 * on or saved for this one; the tracker names the task again and it is read afresh.
	 */
	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged e)
	{
		forgetAccount();
	}

	/** A stored task changed by another hand than save(), a config sync or an import: the list is read again. */
	@Subscribe
	public void onConfigChanged(ConfigChanged e)
	{
		if (SlayerSuiteConfig.GROUP.equals(e.getGroup()) && e.getKey() != null && e.getKey().startsWith(PREFIX))
		{
			allCache.clear();
		}
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		tickPending();
		if (++pointsTick % 25 == 1)
		{
			computePointsSummary();
		}
		// asking starts the wait again: stats that cannot be saved are tried once an interval, not on every tick
		if (current != null && dirty && saveClock.due(System.currentTimeMillis()))
		{
			save(snapshot());
			saveAssignment();
		}
		int mort = tracker.getMortimerTasks();
		if (mort > 0)
		{
			Ledger l = ledger();
			boolean changed;
			synchronized (l)
			{
				changed = l.mortimerTasks != mort;
				if (changed)
				{
					l.mortimerTasks = mort;
				}
			}
			if (changed)
			{
				saveLedger();
			}
		}
	}

	/** Mortimer tasks completed: this session's chat count, else the last one remembered; 0 when never seen. */
	public int mortimerTasks()
	{
		int live = tracker.getMortimerTasks();
		if (live > 0)
		{
			return live;
		}
		Ledger l = ledger();
		synchronized (l)
		{
			return l.mortimerTasks;
		}
	}

	// ---------------------------------------------------------------- advice

	/** "92/h, 41k xp/h, 160k gp/h over 3 tasks", or "no history yet". */
	public String summary(TaskStats s)
	{
		if (s == null || !s.hasRate())
		{
			return "No history for this task yet.";
		}
		return "Your history: " + Math.round(s.killsPerHour()) + " kills/h, " + TripMath.formatK(Math.round(s.xpPerHour())) + " xp/h, "
			+ TripMath.formatK(Math.round(s.gpPerHour())) + " gp/h " + (s.getTasksFinished() == 0 ? "from " + s.getKills() + " kills so far." : "over " + s.getTasksFinished() + (s.getTasksFinished() == 1 ? " task." : " tasks."));
	}

	/** Compares this task's measured xp/h with the median of every task you have history for. */
	String computeAdvice(TaskStats s)
	{
		if (s == null || s.getKills() < ADVICE_MIN_KILLS || !s.hasRate())
		{
			return null;
		}
		List<Double> rates = new ArrayList<>();
		for (TaskStats t : all())
		{
			if (t.getKills() >= ADVICE_MIN_KILLS && t.hasRate())
			{
				rates.add(t.xpPerHour());
			}
		}
		if (rates.size() < 3)
		{
			return null;
		}
		rates.sort(Double::compare);
		double median = rates.get(rates.size() / 2);
		if (median <= 0)
		{
			return null;
		}
		double pct = s.xpPerHour() / median * 100.0;
		if (pct < config.skipBelowPercent())
		{
			double chance = tracker.rollChance();
			String roll = chance > 0 ? " It is " + Math.round(chance * 100) + "% of this master's rolls" + (chance >= 0.06 ? ": worth blocking." : ": skipping is enough.") : "";
			int have = tracker.getSlayerPoints();
			PointsSummary ps = pointsSummary;
			String payback = ps != null && ps.getSkipPaybackTasks() > 0 ? ", about " + String.format("%.1f", ps.getSkipPaybackTasks()) + " tasks of points at " + ps.getMaster() : "";
			String cost = have > 0 ? " A skip costs 30 points" + payback + " (you have " + String.format("%,d", have) + ")" + (chance >= 0.06 ? ", a block 100." : ".") : "";
			return "Low for you: " + Math.round(pct) + "% of your median xp/h. Consider skipping." + roll + cost;
		}
		if (pct > 150)
		{
			return "One of your best tasks (" + Math.round(pct) + "% of your median xp/h).";
		}
		return null;
	}
}
