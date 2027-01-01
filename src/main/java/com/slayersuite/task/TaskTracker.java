package com.slayersuite.task;

import com.slayersuite.data.LocationRecord;
import com.slayersuite.data.SlayerDataset;
import com.slayersuite.data.TaskRecord;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.NPC;
import net.runelite.api.WorldView;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.InteractingChanged;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.NpcDespawned;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.events.StatChanged;
import net.runelite.api.Skill;
import net.runelite.api.NPCComposition;
import net.runelite.client.config.ConfigManager;
import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.data.MonsterRecord;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import java.util.regex.Matcher;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.plugins.slayer.SlayerPluginService;

/**
 * Wraps the core Slayer plugin's service: current task, amounts, live targets,
 * plus what the service does not give us: kill timestamps for an ETA, the
 * dataset record, the dataset location you are standing in, superior spawns.
 */
@Slf4j
@Singleton
public class TaskTracker
{
	private static final String SUPERIOR_MESSAGE = "A superior foe has appeared...";
	private static final Pattern TASK_COMPLETE = Pattern.compile("^You've completed .*(task|Slayer master).*|^You have completed your task.*|^You've completed your task.*");
	private static final Pattern POINTS_AWARDED = Pattern.compile("received ([\\d,]+) points?");
	private static final Pattern MORTIMER_TASKS = Pattern.compile("completed ([\\d,]+) Mortimer tasks?");
	/** The game's own assignment lines: gem check, new task, partner task. We trust these over the core plugin. */
	private static final Pattern[] ASSIGNED = {
		Pattern.compile("^You're assigned to kill (?:the )?(?<name>.+?)(?: (?:in|on|south of) (?:the )?(?<loc>.+?))?; only (?<n>[\\d,]+) more to go\\.?$"),
		Pattern.compile("^Your new task is to kill (?<n>[\\d,]+) (?<name>.+?)(?: (?:in|on|south of) (?:the )?(?<loc>.+?))?\\.?$"),
		Pattern.compile("^You've been assigned to kill (?<n>[\\d,]+) (?<name>.+?)(?: (?:in|on|south of) (?:the )?(?<loc>.+?))?\\.?$"),
		Pattern.compile("^You have received a new Slayer assignment.*?: (?:the )?(?<name>.+?) \\((?<n>[\\d,]+)\\)\\.?$"),
		Pattern.compile("^(?:Your|The) (?:new )?(?:Slayer )?(?:task|assignment) (?:is|from .+? is) to kill (?<n>[\\d,]+) (?<name>.+?)\\.?$"),
	};

	private final Client client;
	private final SlayerPluginService slayerService;
	private final SlayerDataset dataset;
	private final EventBus eventBus;
	private final ConfigManager configManager;
	private final GameTaskTable table;
	/** The task as the game's own tables name it; null when none or unavailable. */
	@Getter
	private GameTaskTable.GameTask gameTask;
	/** The tables are read on the next tick whatever its turn: the task was just finished. */
	private boolean rereadTask;
	@Getter
	private boolean fromGame;

	/**
	 * When the game's chat says one thing and the core plugin another (new slayer masters store
	 * tasks in values the core plugin may not read), this holds what the game said.
	 */
	@Getter
	private boolean fromChat;
	private String chatName;
	private int chatRemaining;
	private int chatInitial;
	private long chatSince;
	private int lastSlayerXp = -1;
	private List<NPC> nameTargets = Collections.emptyList();

	// Var sniffer: what changed in the last few seconds, dumped around slayer messages.
	private final java.util.ArrayDeque<String> recentVars = new java.util.ArrayDeque<>();
	private final Map<Integer, Integer> countCandidates = new LinkedHashMap<>();
	private final Map<Integer, Integer> varbitCandidates = new LinkedHashMap<>();
	private static final int VARBIT_SCAN_MAX = 20000;
	private int discoveredCountVarp = -1;
	private int discoveredCountVarbit = -1;
	/** A task was just named in chat: the next tick decides whether the value holding its count has to be looked for. */
	private boolean countSearchDue;
	/** True when the standard kill-count value matched the game's own count at assignment: use it directly. */
	private boolean countFromStandardVarp;

	@Getter
	private String taskName;
	@Getter
	private String taskLocation;
	@Getter
	private int remaining;
	@Getter
	private int initial;
	@Getter
	private TaskRecord record;
	@Getter
	private LocationRecord currentLocation;
	@Getter
	private long taskSeenAt;
	@Getter
	private int killsThisSession;
	@Getter
	private long lastKillAt;
	@Getter
	private long lastSuperiorAt;
	/** Your superior standing now, from its spawn until it dies or leaves; null otherwise. Another player's is never it. */
	@Getter
	private NPC superior;
	/** Tells your superior from another player's: by the game's chat line, which only you get for yours. */
	private final SuperiorWatch<NPC> superiorWatch = new SuperiorWatch<>();
	@Getter
	private String superiorName;
	@Getter
	private long superiorSpawnAt;
	/** True once you have targeted or hit it. */
	@Getter
	private boolean superiorEngaged;
	/** A rehearsal superior (the nearest monster standing in) ends at this time; 0 for the real thing. */
	private long superiorTestUntil;
	/** Last time you attacked a task monster or one attacked you. */
	@Getter
	private long lastTargetContactAt;
	/** Current Slayer reward points and task streak, read from the client each tick. */
	@Getter
	private int slayerPoints;
	@Getter
	private int taskStreak;
	private int pointsAtTaskStart = -1;
	/** Spend detection: the balance last tick, and a drop waiting to be explained by a task change. */
	private int prevPoints = -1;
	private int prevStreak = -1;
	private int pendingSpend;
	private int lastDrop;
	private long pendingSpendAt;
	/** The Slayer rewards screen is open: a task that goes away now was skipped or blocked, not finished. */
	private boolean rewardsOpen;
	private static final long SPEND_MATCH_MS = 10_000L;
	@Getter
	private boolean storageUnlocked;
	/** Mortimer's bonus on the current task, from the game's own values each tick; NONE on another master's task. */
	@Getter
	private volatile TaskModifier modifier = TaskModifier.NONE;
	/** Points when this session first read them, for "+N this session". */
	@Getter
	private int pointsAtSessionStart = -1;
	/** From "You've completed N Mortimer tasks"; -1 until seen. */
	@Getter
	private int mortimerTasks = -1;
	/** Wall time the Mortimer count was last read from chat. */
	@Getter
	private long mortimerAt;
	private int lastPointsAwarded;
	private long lastPointsAwardedAt;
	/** Our own completion detection, independent of the core plugin clearing the task. */
	private int lastCount = -1;
	private final LoginWatch login = new LoginWatch();
	/** When the first game tick came after the last login, hop or reconnect; 0 until it has. */
	private long loggedInAt;
	private static final long SETTLE_MS = 5_000L;
	private long pendingFinishAt;
	private String pendingFinishName;
	private String finishedName;
	/** When the last task ended; the loop guide runs from it. */
	@Getter
	private long finishedAt;
	/** The master whose list the current (or last) task came from, as the game's tables say; -1 unknown. */
	@Getter
	private int lastMasterId = -1;
	/** The Slayer master you last spoke to, and when. */
	@Getter
	private String lastMasterName;
	@Getter
	private long lastMasterAt;
	private static final java.util.Set<String> MASTER_NAMES = new java.util.HashSet<>(java.util.Arrays.asList(
		"Turael", "Aya", "Spria", "Mazchna", "Achtryn", "Vannaka", "Chaeldar", "Konar quo Maten", "Nieve", "Steve", "Duradel", "Kuradal", "Krystilia", "Mortimer"));
	/** Last task name we held, kept after it clears so a late finish message can still be attributed. */
	private String lastTaskName;

	/** Kills per hour while slaying: counted from the first contact, leaning on history early on. */
	private final KillRate rate = new KillRate();
	/** Kills per hour from stored history, used for the ETA until this session has its own data. */
	@Getter
	@Setter
	private double priorKph;
	private long completionMessageAt;
	private int regionCheckTick;

	@Inject
	public TaskTracker(Client client, SlayerPluginService slayerService, SlayerDataset dataset, EventBus eventBus, ConfigManager configManager, GameTaskTable table)
	{
		this.table = table;
		this.client = client;
		this.slayerService = slayerService;
		this.dataset = dataset;
		this.eventBus = eventBus;
		this.configManager = configManager;
		String v = configManager.getConfiguration(SlayerSuiteConfig.GROUP, "discoveredCountVarp");
		String b = configManager.getConfiguration(SlayerSuiteConfig.GROUP, "discoveredCountVarbit");
		try
		{
			discoveredCountVarp = v == null ? -1 : Integer.parseInt(v);
			discoveredCountVarbit = b == null ? -1 : Integer.parseInt(b);
		}
		catch (NumberFormatException ignored)
		{
			// none discovered yet
		}
	}

	/** Live targets: the core plugin's list when it knows the same task, else NPCs whose names match the task. */
	public List<NPC> getTargets()
	{
		if (fromChat || (fromGame && !nameTargets.isEmpty()))
		{
			return nameTargets;
		}
		List<NPC> t = slayerService.getTargets();
		return t == null ? Collections.emptyList() : t;
	}

	private volatile double cachedRollChance = -1;

	/** Share of the current master's rolls that land on this task, 0..1, or -1. Safe from any thread (cached each tick). */
	public double rollChance()
	{
		return cachedRollChance;
	}

	private void refreshRollChance()
	{
		GameTaskTable.GameTask gt = gameTask;
		cachedRollChance = gt == null ? -1 : table.rollChance(gt.getMasterId(), gt.getTaskId());
	}

	private int savedInitial(String name)
	{
		try
		{
			String v = configManager.getRSProfileConfiguration(SlayerSuiteConfig.GROUP, "initial." + com.slayersuite.data.ItemNames.key(name));
			return v == null ? 0 : Integer.parseInt(v);
		}
		catch (RuntimeException e)
		{
			return 0;
		}
	}

	private void saveInitial(String name, int initial)
	{
		if (configManager.getRSProfileKey() != null)
		{
			configManager.setRSProfileConfiguration(SlayerSuiteConfig.GROUP, "initial." + com.slayersuite.data.ItemNames.key(name), Integer.toString(initial));
		}
	}

	/**
	 * The assignment is over, finished or paid away. Its size is kept only while it runs, for a login
	 * mid-task; left behind, the next assignment of this task would take it for its own and start part-done.
	 */
	private void forgetInitial(String name)
	{
		if (name == null || configManager.getRSProfileKey() == null)
		{
			return;
		}
		try
		{
			configManager.unsetRSProfileConfiguration(SlayerSuiteConfig.GROUP, "initial." + com.slayersuite.data.ItemNames.key(name));
		}
		catch (RuntimeException ignored)
		{
			// config unavailable
		}
	}

	/**
	 * Whether a task the game's tables name for the first time is a new assignment. Straight after another
	 * task it is. After no task it is new when no size is saved for it: the size of a running assignment is
	 * saved and goes when it ends, so a saved size means a login mid-task. A saved size smaller than what is
	 * left to kill was left by an earlier assignment, since a count never goes up.
	 */
	static boolean newAssignment(boolean replacesTask, int savedSize, int remaining)
	{
		return replacesTask || savedSize <= 0 || remaining > savedSize;
	}

	/** The plugin starts or stops: nothing is carried over. */
	public void reset()
	{
		forgetAccount();
		login.reset();
	}

	/**
	 * Forgets everything that belongs to an account: the task and what the chat said of it, points and
	 * streak and a spend being matched, the Mortimer count, the last finish and the last master. Nothing
	 * stored is touched. The next tick reads the task from the game again, as at a first login.
	 */
	private void forgetAccount()
	{
		gameTask = null;
		rereadTask = false;
		fromGame = false;
		fromChat = false;
		chatName = null;
		chatRemaining = 0;
		chatInitial = 0;
		chatSince = 0;
		lastSlayerXp = -1;
		nameTargets = Collections.emptyList();
		countCandidates.clear();
		varbitCandidates.clear();
		countSearchDue = false;
		countFromStandardVarp = false;
		taskName = null;
		taskLocation = null;
		remaining = 0;
		initial = 0;
		record = null;
		currentLocation = null;
		taskSeenAt = 0;
		rate.reset();
		killsThisSession = 0;
		lastKillAt = 0;
		lastTargetContactAt = 0;
		priorKph = 0;
		cachedRollChance = -1;
		superior = null;
		superiorName = null;
		superiorSpawnAt = 0;
		superiorEngaged = false;
		superiorTestUntil = 0;
		lastSuperiorAt = 0;
		superiorWatch.clear();
		slayerPoints = 0;
		taskStreak = 0;
		storageUnlocked = false;
		modifier = TaskModifier.NONE;
		pointsAtTaskStart = -1;
		pointsAtSessionStart = -1;
		prevPoints = -1;
		prevStreak = -1;
		pendingSpend = 0;
		lastDrop = 0;
		pendingSpendAt = 0;
		mortimerTasks = -1;
		mortimerAt = 0;
		lastPointsAwarded = 0;
		lastPointsAwardedAt = 0;
		completionMessageAt = 0;
		lastCount = -1;
		pendingFinishAt = 0;
		pendingFinishName = null;
		finishedName = null;
		finishedAt = 0;
		lastTaskName = null;
		lastMasterId = -1;
		lastMasterName = null;
		lastMasterAt = 0;
	}

	public boolean hasTask()
	{
		return taskName != null && !taskName.isEmpty();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		boolean arrived = login.arrived(e.getGameState());
		if (e.getGameState() == GameState.LOGIN_SCREEN || e.getGameState() == GameState.HOPPING)
		{
			superior = null;
			superiorEngaged = false;
			superiorTestUntil = 0;
			superiorWatch.clear();
		}
		if (e.getGameState() == GameState.LOGIN_SCREEN || e.getGameState() == GameState.HOPPING)
		{
			rate.pause();
			// the client zeroes every varp here: that is not a task reaching zero
			pendingFinishAt = 0;
			pendingFinishName = null;
			lastCount = -1;
		}
		else if (arrived)
		{
			// the settle window runs from the first tick after a login or hop, so a slow first scene load
			// does not use it up; a scene load later on leaves it alone
			loggedInAt = 0;
		}
	}

	/**
	 * Another account logged in, or this one moved to a world that keeps its own profile. What is held
	 * was read for the last one: its task, its points, its count of Mortimer tasks. Kept, it would be
	 * taken for this account's and written into its history.
	 */
	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged e)
	{
		String old = taskName;
		forgetAccount();
		if (old != null)
		{
			// the other parts hold the task too: the way to it, its alerts, what the trip measured
			eventBus.post(new TaskChanged(old, null));
		}
	}

	/** True once the game has had a few seconds after login to send the real task values. */
	private boolean settled()
	{
		return client.getGameState() == GameState.LOGGED_IN && loggedInAt > 0 && System.currentTimeMillis() - loggedInAt > SETTLE_MS;
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		if (loggedInAt == 0)
		{
			loggedInAt = System.currentTimeMillis();
		}
		if (superiorTestUntil > 0 && (superior == null || System.currentTimeMillis() > superiorTestUntil || superiorEngaged && System.currentTimeMillis() > superiorTestUntil - 15_000L))
		{
			String name = superiorName;
			boolean had = superior != null;
			superior = null;
			superiorTestUntil = 0;
			if (had)
			{
				eventBus.post(new SuperiorGone(name, true));
			}
		}
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			slayerPoints = client.getVarbitValue(VarbitID.SLAYER_POINTS);
			prevStreak = taskStreak;
			taskStreak = client.getVarbitValue(VarbitID.SLAYER_TASKS_COMPLETED);
			storageUnlocked = client.getVarbitValue(VarbitID.SLAYER_UNLOCK_STORAGE) > 0;
			TaskModifier mod = table.currentModifier();
			int masterOfTask = currentMasterId();
			// the values can linger in the client, so only a task the tables put on Mortimer's list carries one
			modifier = mod.present() && masterOfTask >= 0 && masterOfTask != 10 ? TaskModifier.NONE : mod;
			if (pointsAtSessionStart < 0 && slayerPoints > 0)
			{
				pointsAtSessionStart = slayerPoints;
			}
			if (prevPoints > 0 && slayerPoints < prevPoints)
			{
				// points left the balance: a skip or block shows up as a task change within seconds, anything else is the shop
				lastDrop = prevPoints - slayerPoints;
				pendingSpend += lastDrop;
				pendingSpendAt = System.currentTimeMillis();
			}
			prevPoints = slayerPoints;
			int masterNow = currentMasterId();
			if (masterNow >= 0)
			{
				lastMasterId = masterNow;
			}
			if (pendingSpend > 0 && System.currentTimeMillis() - pendingSpendAt > SPEND_MATCH_MS)
			{
				eventBus.post(new PointsSpent(PointsSpent.Kind.OTHER, pendingSpend, null, slayerPoints));
				pendingSpend = 0;
			}
		}
		String name = slayerService.getTask();
		if (name != null && name.isEmpty())
		{
			name = null;
		}
		int rem = slayerService.getRemainingAmount();
		int ini = slayerService.getInitialAmount();
		String loc = slayerService.getTaskLocation();

		// 1. The game's own tables: exact name, count and area, every master, no gem check.
		if (regionCheckTick % 2 == 0 || gameTask == null || rereadTask)
		{
			rereadTask = false;
			gameTask = table.currentTask();
			if (regionCheckTick % 20 == 0 || cachedRollChance < 0)
			{
				refreshRollChance();
			}
		}
		// the size saved for the task before this tick saves one itself: none means a new assignment (below)
		int savedBefore = 0;
		if (gameTask != null)
		{
			fromGame = true;
			name = gameTask.getName();
			rem = gameTask.getRemaining();
			if (gameTask.getArea() != null && !gameTask.getArea().isEmpty())
			{
				loc = gameTask.getArea();
			}
			int saved = savedInitial(name);
			savedBefore = saved;
			ini = Math.max(rem, Math.max(saved, chatName != null && sameTask(chatName, name) ? chatInitial : 0));
			if (ini > saved)
			{
				saveInitial(name, ini);
			}
			chatName = null;
			fromChat = false;
			if (regionCheckTick % 2 == 0)
			{
				List<NPC> coreTargets = slayerService.getTargets();
				nameTargets = coreTargets != null && !coreTargets.isEmpty() && name.equalsIgnoreCase(slayerService.getTask()) ? Collections.emptyList() : findTargetsByName();
			}
		}
		else
		{
			fromGame = false;
		}
		if (gameTask == null && chatName == null && client.getGameState() == GameState.LOGGED_IN && regionCheckTick % 10 == 0)
		{
			restoreChatTask();
		}
		// 2. The game's own words win over the core plugin when they disagree.
		if (gameTask == null && chatName != null)
		{
			boolean coreAgrees = name != null && sameTask(name, chatName) && (rem == chatRemaining || Math.abs(rem - chatRemaining) <= 1);
			if (coreAgrees && System.currentTimeMillis() - chatSince > 3_000L)
			{
				chatName = null; // the core plugin caught up; back to it
				fromChat = false;
				log.debug("Slayer Suite: core plugin now agrees ({} x{}), using it", name, rem);
			}
			else
			{
				fromChat = true;
				name = chatName;
				rem = chatRemaining;
				ini = Math.max(chatInitial, chatRemaining);
				if (regionCheckTick % 2 == 0)
				{
					nameTargets = findTargetsByName();
				}
			}
		}
		else
		{
			fromChat = false;
		}
		if (countSearchDue)
		{
			// Decided here and not when the chat line came: by now the tick's values are in and the game's
			// tables have had their turn. Candidates of an earlier assignment never carry over.
			countSearchDue = false;
			countCandidates.clear();
			varbitCandidates.clear();
			if (client.getGameState() == GameState.LOGGED_IN && countSearchNeeded(fromChat, countFromStandardVarp,
				discoveredCountVarp, discoveredCountVarbit, client.getVarpValue(VarPlayerID.SLAYER_COUNT), chatRemaining))
			{
				noteCountCandidates(chatRemaining);
			}
		}

		// kill count varp: the task is done the moment it reaches zero, whatever the core plugin does next
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			int count = fromGame ? client.getVarpValue(VarPlayerID.SLAYER_COUNT)
				: fromChat && countFromStandardVarp ? client.getVarpValue(VarPlayerID.SLAYER_COUNT)
				: fromChat && discoveredCountVarp >= 0 ? client.getVarpValue(discoveredCountVarp)
				: fromChat && discoveredCountVarbit >= 0 ? client.getVarbitValue(discoveredCountVarbit)
				: fromChat ? -1 : client.getVarpValue(VarPlayerID.SLAYER_COUNT);
			if (settled() && count >= 0 && taskName != null && lastCount > 0 && count == 0 && pendingFinishAt == 0 && !recentlyFinished(taskName))
			{
				pendingFinishAt = System.currentTimeMillis(); // give the points message two ticks to arrive
				pendingFinishName = taskName;
			}
			if (count >= 0)
			{
				lastCount = count;
			}
			if (fromChat && count >= 0 && count < chatRemaining)
			{
				int delta = chatRemaining - count;
				chatRemaining = count; // the game's own counter is counting for us
				long now = System.currentTimeMillis();
				rate.kills(now, delta);
				lastKillAt = now;
				lastTargetContactAt = now;
				killsThisSession += delta;
				remaining = count;
				eventBus.post(new KillCounted(count, delta));
				saveChatTask();
			}
		}
		if (pendingFinishAt > 0 && System.currentTimeMillis() - pendingFinishAt >= 1300L)
		{
			pendingFinishAt = 0;
			fireFinished(pendingFinishName != null ? pendingFinishName : (taskName != null ? taskName : lastTaskName));
			pendingFinishName = null;
			chatName = null;
			fromChat = false;
			saveChatTask();
		}

		boolean nameChanged = !equalsIgnoreCase(name, taskName);
		if (nameChanged)
		{
			String old = taskName;
			taskName = name;
			taskLocation = loc;
			record = name == null ? null : dataset.find(name);
			boolean started = name != null && fromGame && newAssignment(old != null, savedBefore, rem);
			if (started)
			{
				// a new assignment: its size is the count we see now, whatever the chat line or an earlier one left
				saveInitial(name, rem);
				ini = rem;
			}
			// otherwise first sight this session (login mid-task): ini holds the largest size we know
			rate.reset();
			killsThisSession = 0;
			taskSeenAt = System.currentTimeMillis();
			currentLocation = null;
			long tNow = System.currentTimeMillis();
			boolean countZero = client.getGameState() == GameState.LOGGED_IN && client.getVarpValue(VarPlayerID.SLAYER_COUNT) == 0;
			boolean saidDone = tNow - completionMessageAt < 10_000L;
			// A skip or block also empties the game's kill counter: points taken moments ago, or the rewards
			// screen still open, mean the task was paid away, and only the completion message says otherwise.
			boolean paidAway = pendingSpend > 0 && tNow - pendingSpendAt <= SPEND_MATCH_MS && (lastDrop == 30 || lastDrop == 100);
			boolean finishedNow = settled() && name == null && old != null && (saidDone || ((remaining <= 0 || countZero) && !paidAway && !rewardsOpen));
			if (old != null && !finishedNow && pendingSpend > 0 && System.currentTimeMillis() - pendingSpendAt <= SPEND_MATCH_MS)
			{
				// the task went away right after points were taken: the last drop is the skip (30) or block (100);
				// anything taken before it in the same visit was the shop
				PointsSpent.Kind kind = lastDrop == 100 ? PointsSpent.Kind.BLOCK : lastDrop == 30 ? PointsSpent.Kind.SKIP : PointsSpent.Kind.OTHER;
				log.debug("Slayer Suite: {} {} for {} points", kind, old, lastDrop);
				if (pendingSpend - lastDrop > 0)
				{
					eventBus.post(new PointsSpent(PointsSpent.Kind.OTHER, pendingSpend - lastDrop, null, slayerPoints));
				}
				eventBus.post(new PointsSpent(kind, lastDrop, kind == PointsSpent.Kind.OTHER ? null : old, slayerPoints));
				pendingSpend = 0;
				if (kind != PointsSpent.Kind.OTHER)
				{
					forgetInitial(old);
				}
			}
			else if (old != null && name == null && !finishedNow && remaining > 0 && storageUnlocked && prevStreak >= 0 && taskStreak == prevStreak)
			{
				// gone with kills left, nothing paid, streak intact: into task storage
				log.debug("Slayer Suite: task {} stored with {} left", old, remaining);
				eventBus.post(new TaskStored(old, remaining));
			}
			if (finishedNow)
			{
				fireFinished(old);
			}
			if (name != null)
			{
				lastTaskName = name;
			}
			pendingFinishAt = 0;
			pendingFinishName = null;
			pointsAtTaskStart = name == null ? -1 : slayerPoints;
			log.debug("Slayer Suite: task {} -> {}", old, name);
			remaining = rem;
			initial = ini;
			eventBus.post(new TaskChanged(old, name));
			if (started)
			{
				// after TaskChanged: the history has the new task by now, and the start is counted for it
				eventBus.post(new AssignmentStarted(name, rem));
			}
			if (name != null && record == null)
			{
				log.debug("Slayer Suite: no dataset record for task '{}'", name);
			}
		}
		else if (name != null)
		{
			if (rem < remaining && remaining > 0)
			{
				int delta = remaining - rem;
				long now = System.currentTimeMillis();
				rate.kills(now, delta);
				lastKillAt = now;
				lastTargetContactAt = now;
				killsThisSession += delta;
				remaining = rem;
				eventBus.post(new KillCounted(rem, delta));
			}
			else
			{
				if (rem > remaining && fromGame)
				{
					// the count went up on the same task: a new assignment of the same monster
					saveInitial(name, rem);
					ini = rem;
					rate.reset();
					killsThisSession = 0;
					taskSeenAt = System.currentTimeMillis();
					eventBus.post(new AssignmentStarted(name, rem));
				}
				remaining = rem;
			}
			if (ini != initial)
			{
				initial = ini;
			}
			taskLocation = loc;
		}


		if (++regionCheckTick % 5 == 0)
		{
			currentLocation = locateFromRegions();
		}
		if (name != null && regionCheckTick % 2 == 0)
		{
			noteTargetContact();
		}
	}

	private void noteTargetContact()
	{
		net.runelite.api.Player me = client.getLocalPlayer();
		if (me == null)
		{
			return;
		}
		List<NPC> targets = getTargets();
		if (targets.isEmpty())
		{
			return;
		}
		net.runelite.api.Actor mine = me.getInteracting();
		if (mine instanceof NPC && targets.contains(mine))
		{
			lastTargetContactAt = System.currentTimeMillis();
			rate.contact(lastTargetContactAt);
			return;
		}
		for (NPC npc : targets)
		{
			if (npc != null && npc.getInteracting() == me)
			{
				lastTargetContactAt = System.currentTimeMillis();
				rate.contact(lastTargetContactAt);
				return;
			}
		}
	}

	private static boolean sameTask(String a, String b)
	{
		String x = com.slayersuite.data.ItemNames.key(a);
		String y = com.slayersuite.data.ItemNames.key(b);
		if (x.equals(y))
		{
			return true;
		}
		String xs = x.endsWith("s") ? x.substring(0, x.length() - 1) : x;
		String ys = y.endsWith("s") ? y.substring(0, y.length() - 1) : y;
		return xs.equals(ys);
	}

	/** NPCs around you whose name matches the task's monsters when the core plugin's list cannot be trusted. */
	private List<NPC> findTargetsByName()
	{
		WorldView wv = client.getTopLevelWorldView();
		if (wv == null || taskName == null)
		{
			return Collections.emptyList();
		}
		List<NPC> out = new ArrayList<>();
		for (NPC npc : wv.npcs())
		{
			if (npc == null)
			{
				continue;
			}
			NPCComposition comp = npc.getTransformedComposition();
			String n = comp == null ? npc.getName() : comp.getName();
			if (n == null)
			{
				continue;
			}
			if (record != null)
			{
				if (record.monsterNamed(n) != null)
				{
					out.add(npc);
					continue;
				}
				for (String c : record.getCoreTargetNames())
				{
					if (n.equalsIgnoreCase(c))
					{
						out.add(npc);
						break;
					}
				}
			}
			else if (sameTask(n, taskName))
			{
				out.add(npc);
			}
		}
		return out;
	}

	private void onAssignmentChat(String name, int count, String loc)
	{
		if (gameTask != null && sameTask(gameTask.getName(), name))
		{
			if (count > savedInitial(name))
			{
				saveInitial(name, count);
			}
			log.debug("Slayer Suite: game tables already name the task ({} x{}); chat agrees", gameTask.getName(), gameTask.getRemaining());
			return;
		}
		String core = slayerService.getTask();
		int coreRem = slayerService.getRemainingAmount();
		boolean agrees = core != null && !core.isEmpty() && sameTask(core, name) && Math.abs(coreRem - count) <= 1;
		log.debug("Slayer Suite: game says task {} x{}{} ; core plugin says {} x{}", name, count, loc == null ? "" : " in " + loc, core, coreRem);
		dumpRecentVars("assignment " + name + " x" + count);
		if (agrees)
		{
			chatName = null;
			return;
		}
		boolean newTask = chatName == null || !sameTask(chatName, name);
		chatName = name;
		chatRemaining = count;
		if (newTask)
		{
			String savedName = configManager.getRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskName");
			String savedInitial = configManager.getRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskInitial");
			// same task as before a relaunch: keep its original size instead of restarting the bar at the current count
			if (savedName != null && sameTask(savedName, name) && savedInitial != null)
			{
				try
				{
					chatInitial = Math.max(count, Integer.parseInt(savedInitial));
				}
				catch (NumberFormatException ignored)
				{
					chatInitial = count;
				}
			}
			else
			{
				chatInitial = count;
			}
			chatSince = System.currentTimeMillis();
			countSearchDue = true;
		}
		countFromStandardVarp = client.getGameState() == GameState.LOGGED_IN && client.getVarpValue(VarPlayerID.SLAYER_COUNT) == count;
		if (countFromStandardVarp)
		{
			log.debug("Slayer Suite: the standard kill-count value matches ({}); counting from it", count);
		}
		if (loc != null && !loc.isEmpty())
		{
			taskLocation = loc;
		}
		saveChatTask();
	}

	private void saveChatTask()
	{
		if (configManager.getRSProfileKey() == null)
		{
			return;
		}
		try
		{
			if (chatName == null)
			{
				configManager.unsetRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskName");
				configManager.unsetRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskInitial");
				configManager.unsetRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskRemaining");
			}
			else
			{
				configManager.setRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskName", chatName);
				configManager.setRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskInitial", Integer.toString(chatInitial));
				configManager.setRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskRemaining", Integer.toString(chatRemaining));
			}
		}
		catch (RuntimeException ignored)
		{
			// config unavailable
		}
	}

	/** After a relaunch: if the kill-count value is still above zero and we saved a task, pick it up again without a gem check. */
	private void restoreChatTask()
	{
		String savedName = configManager.getRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskName");
		if (savedName == null || chatName != null)
		{
			return;
		}
		int count = client.getVarpValue(VarPlayerID.SLAYER_COUNT);
		if (count <= 0)
		{
			return;
		}
		String core = slayerService.getTask();
		if (core != null && !core.isEmpty())
		{
			return; // the core plugin knows the task; nothing to restore
		}
		try
		{
			chatName = savedName;
			chatRemaining = count;
			String savedInitial = configManager.getRSProfileConfiguration(SlayerSuiteConfig.GROUP, "chatTaskInitial");
			chatInitial = savedInitial == null ? count : Math.max(count, Integer.parseInt(savedInitial));
			chatSince = System.currentTimeMillis();
			countFromStandardVarp = true;
			log.debug("Slayer Suite: restored task {} x{} from the last session", chatName, count);
		}
		catch (RuntimeException ignored)
		{
			chatName = null;
		}
	}

	/** Slayer xp drops stand in for kill counting while the count var is unknown. */
	@Subscribe
	public void onStatChanged(StatChanged e)
	{
		if (e.getSkill() != Skill.SLAYER)
		{
			return;
		}
		int xp = e.getXp();
		int delta = lastSlayerXp >= 0 ? xp - lastSlayerXp : 0;
		lastSlayerXp = xp;
		if (!fromChat || delta <= 0 || countFromStandardVarp || discoveredCountVarp >= 0 || discoveredCountVarbit >= 0 || chatRemaining <= 0)
		{
			return;
		}
		double perKill = 0;
		if (record != null)
		{
			MonsterRecord m = record.primaryMonster();
			if (m != null && m.getSlayerXp() != null && m.getSlayerXp() > 0)
			{
				perKill = m.getSlayerXp();
			}
		}
		int kills = perKill > 0 ? (int) Math.max(1, Math.round(delta / perKill)) : 1;
		chatRemaining = Math.max(0, chatRemaining - kills);
		remaining = chatRemaining;
		long now = System.currentTimeMillis();
		rate.kills(now, kills);
		lastKillAt = now;
		lastTargetContactAt = now;
		killsThisSession += kills;
		eventBus.post(new KillCounted(chatRemaining, kills));
		if (chatRemaining == 0 && pendingFinishAt == 0 && !recentlyFinished(taskName))
		{
			pendingFinishAt = now;
		}
	}

	/**
	 * Looking through every value for the one that holds the kill count is slow. It is only worth it when
	 * the task is known from chat alone and nothing counts its kills: the game's tables did not name it,
	 * the standard count value does not hold the number the chat gave, and no counter was found before.
	 */
	static boolean countSearchNeeded(boolean fromChat, boolean standardCounts, int knownVarp, int knownVarbit, int standardCount, int chatCount)
	{
		return fromChat && !standardCounts && knownVarp < 0 && knownVarbit < 0 && standardCount != chatCount;
	}

	/** Notes every value that equals the task's count now; the one that then steps down with your kills is the counter. */
	private void noteCountCandidates(int count)
	{
		countCandidates.clear();
		int[] varps = client.getVarps();
		if (varps != null)
		{
			for (int i = 0; i < varps.length; i++)
			{
				if (varps[i] == count && i != VarPlayerID.SLAYER_COUNT)
				{
					countCandidates.put(i, count);
				}
			}
		}
		if (!countCandidates.isEmpty())
		{
			log.debug("Slayer Suite: varps currently equal to the task count {}: {}", count, countCandidates.keySet());
		}
		// Varbits are packed inside varps; scan them once per assignment.
		varbitCandidates.clear();
		for (int id = 0; id < VARBIT_SCAN_MAX; id++)
		{
			try
			{
				// asking for the value of an id that does not exist throws: the gaps in the range are skipped first
				if (client.getVarbit(id) != null && client.getVarbitValue(id) == count)
				{
					varbitCandidates.put(id, count);
				}
			}
			catch (RuntimeException ignored)
			{
				// not a varbit id
			}
		}
		if (!varbitCandidates.isEmpty())
		{
			log.debug("Slayer Suite: varbits currently equal to the task count {}: {}", count, varbitCandidates.keySet());
		}
		try
		{
			log.debug("Slayer Suite: core-watched slayer vars: varp394={} varp395={} vb4067={} vb15776={} vb15777={} vb15778={}",
				client.getVarpValue(394), client.getVarpValue(395), client.getVarbitValue(4067), client.getVarbitValue(15776), client.getVarbitValue(15777), client.getVarbitValue(15778));
		}
		catch (RuntimeException ignored)
		{
			// older client without those ids
		}
	}

	private void dumpRecentVars(String why)
	{
		if (!recentVars.isEmpty())
		{
			log.debug("Slayer Suite: var changes in the last seconds before [{}]: {}", why, String.join(" | ", recentVars));
		}
	}

	/** For ::ss vars. */
	public String varReport()
	{
		return "task from " + (fromGame ? "game tables (" + gameTask + ")" : fromChat ? "chat" : "core plugin") + "; discovered count varp " + discoveredCountVarp + ", varbit " + discoveredCountVarbit
			+ "; varp candidates " + countCandidates.keySet() + "; varbit candidates " + varbitCandidates.keySet() + "; recent " + String.join(" | ", recentVars);
	}

	/** Slayer master of the current task from the game's tables (10 = Mortimer); -1 when unknown. */
	public int currentMasterId()
	{
		GameTaskTable.GameTask gt = gameTask;
		return gt == null ? -1 : gt.getMasterId();
	}

	private boolean recentlyFinished(String name)
	{
		return finishedName != null && finishedName.equalsIgnoreCase(name) && System.currentTimeMillis() - finishedAt < 60_000L;
	}

	/** Posts TaskFinished once per task, with the points from the chat message or the points delta. */
	private void fireFinished(String name)
	{
		if (name == null || recentlyFinished(name))
		{
			return;
		}
		finishedName = name;
		finishedAt = System.currentTimeMillis();
		int awarded = finishedAt - lastPointsAwardedAt < 15_000L ? lastPointsAwarded
			: (pointsAtTaskStart >= 0 && slayerPoints > pointsAtTaskStart ? slayerPoints - pointsAtTaskStart : 0);
		log.info("Slayer Suite: task finished {} (+{} points, streak {})", name, awarded, taskStreak);
		forgetInitial(name);
		eventBus.post(new TaskFinished(name, awarded, taskStreak));
		// a count cached from before the last kill must not save the size back on the next tick
		rereadTask = true;
	}

	@Subscribe
	public void onInteractingChanged(InteractingChanged e)
	{
		Player me = client.getLocalPlayer();
		if (me == null || e.getSource() != me || !(e.getTarget() instanceof NPC))
		{
			return;
		}
		if (superior != null && e.getTarget() == superior)
		{
			superiorEngaged = true;
		}
		String who = ((NPC) e.getTarget()).getName();
		if (who != null && MASTER_NAMES.contains(who))
		{
			lastMasterName = who;
			lastMasterAt = System.currentTimeMillis();
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded e)
	{
		if (e.getGroupId() == InterfaceID.SLAYER_REWARDS || e.getGroupId() == InterfaceID.SLAYER_REWARDS_TASK_LIST)
		{
			rewardsOpen = true;
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed e)
	{
		if (e.getGroupId() == InterfaceID.SLAYER_REWARDS || e.getGroupId() == InterfaceID.SLAYER_REWARDS_TASK_LIST)
		{
			rewardsOpen = false;
		}
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged e)
	{
		long now = System.currentTimeMillis();
		recentVars.addLast((now / 1000 % 1000) + "s varp" + e.getVarpId() + (e.getVarbitId() >= 0 ? "/vb" + e.getVarbitId() : "") + "=" + e.getValue());
		while (recentVars.size() > 40)
		{
			recentVars.pollFirst();
		}
		if (settled() && e.getVarpId() == VarPlayerID.SLAYER_COUNT && !fromChat && taskName != null && lastCount > 0 && e.getValue() == 0 && pendingFinishAt == 0 && !recentlyFinished(taskName))
		{
			pendingFinishAt = now;
		}
		// A candidate varbit that steps down by one while you fight the task is the real kill counter.
		if (fromChat && discoveredCountVarbit < 0 && discoveredCountVarp < 0 && e.getVarbitId() >= 0 && varbitCandidates.containsKey(e.getVarbitId()))
		{
			int before = varbitCandidates.get(e.getVarbitId());
			if (e.getValue() == before - 1 && now - lastTargetContactAt < 10_000L)
			{
				discoveredCountVarbit = e.getVarbitId();
				configManager.setConfiguration(SlayerSuiteConfig.GROUP, "discoveredCountVarbit", Integer.toString(discoveredCountVarbit));
				log.debug("Slayer Suite: kill counter found: varbit {}", discoveredCountVarbit);
			}
			else
			{
				varbitCandidates.put(e.getVarbitId(), e.getValue());
			}
		}
		// A candidate varp that steps down by one while you fight the task is the real kill counter.
		if (fromChat && discoveredCountVarp < 0 && e.getVarbitId() < 0 && countCandidates.containsKey(e.getVarpId()))
		{
			int before = countCandidates.get(e.getVarpId());
			if (e.getValue() == before - 1 && now - lastTargetContactAt < 10_000L)
			{
				discoveredCountVarp = e.getVarpId();
				configManager.setConfiguration(SlayerSuiteConfig.GROUP, "discoveredCountVarp", Integer.toString(discoveredCountVarp));
				log.debug("Slayer Suite: kill counter found: varp {}", discoveredCountVarp);
			}
			else
			{
				countCandidates.put(e.getVarpId(), e.getValue());
			}
		}
	}

	private LocationRecord locateFromRegions()
	{
		if (record == null)
		{
			return null;
		}
		WorldView wv = client.getTopLevelWorldView();
		int[] regions = wv == null ? null : wv.getMapRegions();
		return dataset.locationFor(record, regions == null ? new int[0] : regions, wv == null ? -1 : wv.getPlane());
	}

	/** One SuperiorSpawned per superior of yours: raised by the game's chat line, never by a spawn alone. */
	private void superiorSeen()
	{
		long now = System.currentTimeMillis();
		if (now - lastSuperiorAt < 30_000L)
		{
			return;
		}
		lastSuperiorAt = now;
		eventBus.post(new SuperiorSpawned(taskName, false));
	}

	@Subscribe
	public void onNpcSpawned(net.runelite.api.events.NpcSpawned e)
	{
		if (record == null || record.getSuperiors().isEmpty() || e.getNpc() == null)
		{
			return;
		}
		net.runelite.api.NPCComposition comp = e.getNpc().getTransformedComposition();
		String name = comp == null ? e.getNpc().getName() : comp.getName();
		if (name == null)
		{
			return;
		}
		for (String sup : record.getSuperiors())
		{
			if (sup != null && sup.equalsIgnoreCase(name))
			{
				// in a shared spot most superiors are another player's: the game's line decides
				long now = System.currentTimeMillis();
				if (superiorWatch.spawned(e.getNpc(), now, tilesFromMe(e.getNpc())))
				{
					standSuperior(e.getNpc(), now);
				}
				return;
			}
		}
	}

	/** Your superior is this one: the outline, the arrow and the reminders follow it. */
	private void standSuperior(NPC npc, long now)
	{
		net.runelite.api.NPCComposition comp = npc.getTransformedComposition();
		String name = comp == null ? npc.getName() : comp.getName();
		superior = npc;
		superiorName = name == null ? "Superior" : name;
		superiorSpawnAt = now;
		superiorEngaged = false;
		superiorTestUntil = 0;
	}

	private int tilesFromMe(NPC npc)
	{
		net.runelite.api.Player me = client.getLocalPlayer();
		if (me == null || npc == null || me.getWorldLocation() == null || npc.getWorldLocation() == null)
		{
			return Integer.MAX_VALUE;
		}
		return me.getWorldLocation().distanceTo(npc.getWorldLocation());
	}

	/**
	 * Rehearses the whole superior alert on the nearest monster: card, sound, sticky warning,
	 * outline, arrow and minimap dot, for twenty-five seconds or until you attack it; then the
	 * SUPERIOR DOWN card. Nothing is recorded. Client thread.
	 */
	public void testSuperior()
	{
		Player me = client.getLocalPlayer();
		WorldView wv = client.getTopLevelWorldView();
		NPC pick = null;
		int best = Integer.MAX_VALUE;
		if (me != null && wv != null)
		{
			WorldPoint here = me.getWorldLocation();
			for (NPC n : wv.npcs())
			{
				if (n == null || n.getName() == null || n.getWorldLocation() == null || n.getWorldLocation().getPlane() != here.getPlane())
				{
					continue;
				}
				int d = here.distanceTo(n.getWorldLocation());
				if (d < best)
				{
					best = d;
					pick = n;
				}
			}
		}
		superior = pick;
		superiorName = pick == null ? "Test superior" : pick.getName() + " (test)";
		superiorSpawnAt = System.currentTimeMillis();
		superiorEngaged = false;
		superiorTestUntil = superiorSpawnAt + 25_000L;
		eventBus.post(new SuperiorSpawned(taskName != null ? taskName : "Test task", true));
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned e)
	{
		superiorWatch.gone(e.getNpc());
		if (superior != null && e.getNpc() == superior)
		{
			boolean dead = superior.isDead() || superior.getHealthRatio() == 0;
			String name = superiorName;
			superior = null;
			eventBus.post(new SuperiorGone(name, dead));
		}
	}

	@Subscribe
	public void onActorDeath(ActorDeath e)
	{
		if (superior != null && e.getActor() == superior)
		{
			String name = superiorName;
			superior = null;
			eventBus.post(new SuperiorGone(name, true));
		}
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied e)
	{
		if (superior != null && e.getActor() == superior && e.getHitsplat() != null && e.getHitsplat().isMine())
		{
			superiorEngaged = true;
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage e)
	{
		if (e.getType() != ChatMessageType.GAMEMESSAGE && e.getType() != ChatMessageType.SPAM)
		{
			return;
		}
		String msg = e.getMessage();
		if (msg == null)
		{
			return;
		}
		String plain = msg.replaceAll("<[^>]*>", "").trim();
		if (plain.regionMatches(true, 0, "Slayer Suite:", 0, 13))
		{
			// the plugin's own lines come back as chat events too; they are never the game speaking
			return;
		}
		Matcher mort = MORTIMER_TASKS.matcher(plain);
		// "You've completed N Mortimer tasks; return to a Slayer master" is also printed when you check
		// the task on a helmet or gem, so it never counts as a completion on its own
		boolean mortimerLine = mort.find();
		if (mortimerLine)
		{
			try
			{
				mortimerTasks = Integer.parseInt(mort.group(1).replace(",", ""));
				mortimerAt = System.currentTimeMillis();
			}
			catch (NumberFormatException ignored)
			{
				// leave as is
			}
		}
		for (Pattern a : ASSIGNED)
		{
			Matcher m = a.matcher(plain);
			if (m.find())
			{
				try
				{
					String loc = null;
					try
					{
						loc = m.group("loc");
					}
					catch (IllegalArgumentException ignored)
					{
						// pattern without a location group
					}
					onAssignmentChat(m.group("name").trim(), Integer.parseInt(m.group("n").replace(",", "")), loc);
				}
				catch (RuntimeException ignored)
				{
					// odd message shape; ignore
				}
				return;
			}
		}
		if (plain.startsWith(SUPERIOR_MESSAGE))
		{
			long now = System.currentTimeMillis();
			NPC mine = superiorWatch.said(now);
			if (mine != null)
			{
				standSuperior(mine, now);
			}
			superiorSeen();
		}
		else if (!mortimerLine && TASK_COMPLETE.matcher(plain).find())
		{
			completionMessageAt = System.currentTimeMillis();
			Matcher pm = POINTS_AWARDED.matcher(plain);
			if (pm.find())
			{
				try
				{
					lastPointsAwarded = Integer.parseInt(pm.group(1).replace(",", ""));
					lastPointsAwardedAt = completionMessageAt;
				}
				catch (NumberFormatException ignored)
				{
					// leave the delta fallback to it
				}
			}
			dumpRecentVars("completion");
			pendingFinishAt = 0;
			pendingFinishName = null;
			fireFinished(taskName != null ? taskName : lastTaskName);
			chatName = null;
			fromChat = false;
			saveChatTask();
		}
	}

	/** Your own kills per hour in this stretch of slaying; 0 until it has a fair sample. */
	public double killsPerHour()
	{
		return rate.live(System.currentTimeMillis());
	}

	/** Milliseconds until the task is done at the current rate; -1 when unknown. */
	public long etaMillis()
	{
		double kph = effectiveKph();
		if (kph <= 0 || remaining <= 0)
		{
			return -1;
		}
		return (long) (remaining / kph * 3_600_000.0);
	}

	/** The rate to show and plan with: yours, leaning on your history for the task early in a stretch. */
	public double effectiveKph()
	{
		return rate.shown(System.currentTimeMillis(), priorKph);
	}

	/** True while the rate shown rests on earlier slaying, not yet on this stretch. */
	public boolean isEtaFromHistory()
	{
		return killsPerHour() <= 0 && effectiveKph() > 0;
	}

	public long timeOnTaskMillis()
	{
		return taskSeenAt == 0 ? 0 : System.currentTimeMillis() - taskSeenAt;
	}

	/** Progress 0..1 of the current assignment (kills done / initial). */
	public double progress()
	{
		if (initial <= 0)
		{
			return 0;
		}
		return Math.max(0, Math.min(1.0, (initial - remaining) / (double) initial));
	}

	public boolean isInTaskArea()
	{
		return currentLocation != null;
	}

	private static boolean equalsIgnoreCase(String a, String b)
	{
		return a == null ? b == null : a.equalsIgnoreCase(b);
	}

	public static String formatDuration(long ms)
	{
		if (ms < 0)
		{
			return "--";
		}
		long s = ms / 1000;
		long h = s / 3600;
		long m = (s % 3600) / 60;
		if (h > 0)
		{
			return h + "h " + m + "m";
		}
		if (m > 0)
		{
			return m + "m";
		}
		return (s % 60) + "s";
	}
}
