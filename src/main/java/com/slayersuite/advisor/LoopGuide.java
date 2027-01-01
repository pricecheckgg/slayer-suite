package com.slayersuite.advisor;

import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.data.LocationRecord;
import com.slayersuite.data.TravelPoints;
import com.slayersuite.route.RouteService;
import com.slayersuite.task.TaskTracker;
import com.slayersuite.trip.TripTracker;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.eventbus.Subscribe;

/**
 * Keeps the route going once an assignment ends. In the usual order it leads back to the Slayer master you took the
 * task from and, once the new task is yours, to the bank you can reach quickest when you are short of food or space or
 * lack something the task needs. In the other order the bank comes first. The advisor asks it every tick and pins
 * whatever it answers.
 */
@Slf4j
@Singleton
public class LoopGuide
{
	/** The loop runs this long after a task ends, or until the next one. */
	public static final long LOOP_MS = 20 * 60_000L;
	/** Standing at the bank this long without opening it: move on to the master. */
	private static final long BANK_WAIT_MS = 180_000L;
	/** Give the router this long before deciding a bank cannot be reached from here. */
	private static final long PLAN_SETTLE_MS = 4_000L;
	/** The master you spoke to in the last few hours is the one whose task this was. */
	private static final long MASTER_MEMORY_MS = 6 * 3_600_000L;
	private static final int CANDIDATES = 4;
	private static final int FOOD_SHORT = 3;
	private static final int SLOTS_SHORT = 3;
	/** A task counts as just given for this long after you spoke to a master. */
	private static final long ASSIGNED_MS = 5 * 60_000L;
	/** The bank leg for a new task is dropped after this long without a bank. */
	private static final long TASK_BANK_MS = 15 * 60_000L;

	public enum Leg
	{
		NONE, BANK, MASTER
	}

	private final Client client;
	private final SlayerSuiteConfig config;
	private final TaskTracker tracker;
	private final TravelPoints points;
	private final AccountState account;
	private final Provider<TripTracker> trip;
	private final RouteService routes;

	/** The task end this loop belongs to; a new end starts a new loop. */
	private long startedFor;
	@Getter
	private volatile Leg leg = Leg.NONE;
	private volatile LocationRecord target;
	private final List<LocationRecord> candidates = new ArrayList<>();
	private int candidate;
	private long candidateAt;
	private boolean bankOpen;
	private boolean banked;
	private long arrivedAt;
	/** The bank leg is for a task you were just given: it ends at the bank, and the spot comes next. */
	private boolean forTask;
	private long forTaskAt;
	/** A rough count of ticks to a bank, teleports you carry included; the advisor hands it over. Without it the nearest bank in a straight line wins. */
	private java.util.function.ToIntFunction<TravelPoints.Point> bankTicks;
	private LocationRecord masterLoc;
	@Getter
	private volatile String masterName;
	@Getter
	private volatile String bankName;

	@Inject
	public LoopGuide(Client client, SlayerSuiteConfig config, TaskTracker tracker, TravelPoints points, AccountState account, Provider<TripTracker> trip, RouteService routes)
	{
		this.client = client;
		this.config = config;
		this.tracker = tracker;
		this.points = points;
		this.account = account;
		this.trip = trip;
		this.routes = routes;
	}

	public boolean active()
	{
		return leg != Leg.NONE;
	}

	/** True for a spot this guide handed out. */
	public boolean owns(LocationRecord loc)
	{
		return loc != null && (loc == target || loc == masterLoc || candidates.contains(loc));
	}

	/** "Bank first: Edgeville bank, then Konar quo Maten" or "Back to Krystilia". */
	public String describe()
	{
		switch (leg)
		{
			case BANK:
				return "Bank first: " + bankName + (!forTask && masterName != null ? ", then " + masterName : "");
			case MASTER:
				return "Back to " + masterName;
			default:
				return "";
		}
	}

	/** Called each tick without a task, on the client thread: the spot to guide to now, or null. */
	LocationRecord tick(boolean arrivedAtTarget)
	{
		long now = System.currentTimeMillis();
		long fin = tracker.getFinishedAt();
		if (config.loopGuide() == LoopMode.OFF || fin <= 0 || now - fin > LOOP_MS || tracker.hasTask())
		{
			if (leg != Leg.NONE || startedFor != 0)
			{
				reset();
			}
			return null;
		}
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			// a hop, a loading screen or a dropped connection: hold what we have rather than start again
			return leg == Leg.NONE ? null : target;
		}
		if (startedFor != fin)
		{
			begin(fin, now);
		}
		if (leg == Leg.BANK)
		{
			if (arrivedAtTarget && arrivedAt == 0)
			{
				arrivedAt = now;
			}
			boolean done = banked && !bankOpen;
			boolean gaveUp = arrivedAt > 0 && now - arrivedAt > BANK_WAIT_MS;
			if (done || gaveUp)
			{
				toMaster();
			}
			else if (!arrivedAtTarget && now - candidateAt > PLAN_SETTLE_MS && routes.plan() != null && !routes.reached())
			{
				// the router cannot get to this bank from here: the next nearest, then the master
				if (candidate + 1 < candidates.size())
				{
					candidate++;
					target = candidates.get(candidate);
					candidateAt = now;
					bankName = target.getName();
				}
				else
				{
					toMaster();
				}
			}
		}
		if (leg == Leg.MASTER && target == null)
		{
			leg = Leg.NONE;
		}
		return leg == Leg.NONE ? null : target;
	}

	/** Hands over the count the bank choice goes by. */
	void rankBanksBy(java.util.function.ToIntFunction<TravelPoints.Point> ticks)
	{
		bankTicks = ticks;
	}

	/** True while the guide leads to a bank for a task you were just given. */
	public boolean bankingForTask()
	{
		return forTask && leg == Leg.BANK;
	}

	/**
	 * A task has arrived, on the client thread. In the master-first order this is where the bank comes in: the answer
	 * is the bank to go to before the spot, or null to go straight to the spot.
	 */
	LocationRecord assigned(boolean lacking)
	{
		long now = System.currentTimeMillis();
		boolean fresh = tracker.getLastMasterAt() > 0 && now - tracker.getLastMasterAt() < ASSIGNED_MS;
		reset();
		if (config.loopGuide() != LoopMode.MASTER_THEN_BANK || !fresh || client.getGameState() != GameState.LOGGED_IN
			|| !(lacking || suppliesShort()))
		{
			return null;
		}
		candidates.addAll(bankCandidates());
		if (candidates.isEmpty())
		{
			return null;
		}
		forTask = true;
		forTaskAt = now;
		candidateAt = now;
		leg = Leg.BANK;
		target = candidates.get(0);
		bankName = target.getName();
		log.debug("Slayer Suite loop: bank for the new task, {} ({} candidates)", bankName, candidates.size());
		return target;
	}

	/** Called each tick with a task while its bank leg runs: the bank to guide to, or null once the leg is over. */
	LocationRecord tickTask(boolean arrivedAtTarget)
	{
		if (!bankingForTask())
		{
			return null;
		}
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return target;
		}
		long now = System.currentTimeMillis();
		if (arrivedAtTarget && arrivedAt == 0)
		{
			arrivedAt = now;
		}
		// any bank counts: the pinned one is only the quickest the guide could see
		boolean done = banked && !bankOpen;
		boolean gaveUp = (arrivedAt > 0 && now - arrivedAt > BANK_WAIT_MS) || now - forTaskAt > TASK_BANK_MS
			|| config.loopGuide() != LoopMode.MASTER_THEN_BANK;
		if (done || gaveUp)
		{
			reset();
			return null;
		}
		if (!arrivedAtTarget && now - candidateAt > PLAN_SETTLE_MS && routes.plan() != null && !routes.reached())
		{
			// the router cannot get to this bank from here: the next quickest, then straight to the spot
			if (candidate + 1 >= candidates.size())
			{
				reset();
				return null;
			}
			candidate++;
			target = candidates.get(candidate);
			candidateAt = now;
			bankName = target.getName();
		}
		return target;
	}

	/** You pinned something else, or walked into one of the task's spots: the bank leg is over. */
	void dropTaskLeg()
	{
		if (forTask)
		{
			reset();
		}
	}

	private void begin(long fin, long now)
	{
		startedFor = fin;
		candidates.clear();
		candidate = 0;
		candidateAt = now;
		arrivedAt = 0;
		banked = false;
		target = null;
		masterLoc = masterSpot();
		masterName = masterLoc == null ? null : masterLoc.getName();
		if (config.loopGuide() == LoopMode.BANK_THEN_MASTER && suppliesShort())
		{
			candidates.addAll(bankCandidates());
		}
		if (!candidates.isEmpty())
		{
			leg = Leg.BANK;
			target = candidates.get(0);
			bankName = target.getName();
		}
		else
		{
			toMaster();
		}
		log.debug("Slayer Suite loop: {} ({} bank candidates, master {})", leg, candidates.size(), masterName);
	}

	private void toMaster()
	{
		bankName = null;
		target = masterLoc;
		leg = masterLoc == null ? Leg.NONE : Leg.MASTER;
	}

	private void reset()
	{
		startedFor = 0;
		leg = Leg.NONE;
		target = null;
		masterLoc = null;
		masterName = null;
		bankName = null;
		candidates.clear();
		candidate = 0;
		arrivedAt = 0;
		banked = false;
		forTask = false;
		forTaskAt = 0;
	}

	/** The master you spoke to most recently, else the one whose list the finished task came from. */
	private LocationRecord masterSpot()
	{
		TravelPoints.Point p = null;
		String who = tracker.getLastMasterName();
		if (who != null && System.currentTimeMillis() - tracker.getLastMasterAt() < MASTER_MEMORY_MS)
		{
			p = points.master(who);
		}
		if (p == null)
		{
			p = points.masterFor(tracker.getLastMasterId());
		}
		if (p == null)
		{
			return null;
		}
		String place = p.getPlace() == null || p.getPlace().isEmpty() ? "" : " (" + p.getPlace() + ")";
		return spot(p.getName() + place, p);
	}

	private List<LocationRecord> bankCandidates()
	{
		Player me = client.getLocalPlayer();
		if (me == null)
		{
			return Collections.emptyList();
		}
		WorldPoint wp = me.getWorldLocation();
		List<TravelPoints.Point> usable = new ArrayList<>();
		for (TravelPoints.Point b : points.banks())
		{
			if (meets(TravelPoints.requirement(b.getRequirement())))
			{
				usable.add(b);
			}
		}
		List<LocationRecord> out = new ArrayList<>();
		for (TravelPoints.Point b : quickest(usable, bankTicks, wp.getX(), wp.getY(), CANDIDATES))
		{
			out.add(spot(b.getName(), b));
		}
		return out;
	}

	/**
	 * The n banks quickest to reach: by the given count of ticks where there is one, the straight line breaking ties,
	 * else the nearest in a straight line.
	 */
	static List<TravelPoints.Point> quickest(List<TravelPoints.Point> banks, java.util.function.ToIntFunction<TravelPoints.Point> ticks, int x, int y, int n)
	{
		if (ticks == null)
		{
			return TravelPoints.nearest(banks, x, y, n);
		}
		java.util.Map<TravelPoints.Point, Integer> cost = new java.util.IdentityHashMap<>();
		for (TravelPoints.Point b : banks)
		{
			cost.put(b, ticks.applyAsInt(b));
		}
		List<TravelPoints.Point> sorted = new ArrayList<>(banks);
		sorted.sort((a, b) ->
		{
			int c = Integer.compare(cost.get(a), cost.get(b));
			return c != 0 ? c : Integer.compare(TravelPoints.distance(a, x, y), TravelPoints.distance(b, x, y));
		});
		return sorted.size() > n ? new ArrayList<>(sorted.subList(0, n)) : sorted;
	}

	/** Ticks to run this many tiles in a straight line. */
	static int runTicks(int tiles)
	{
		return (Math.max(0, tiles) + 1) / 2;
	}

	private boolean meets(TravelPoints.Requirement r)
	{
		switch (r.kind)
		{
			case NONE:
				return true;
			case QUEST:
				return account.questFinished(r.key);
			case SKILL:
				return account.skillLevel(r.key) >= r.level;
			case DIARY:
				return account.diaryComplete(r.key);
			default:
				return false;
		}
	}

	/** Fewer than three food, or three or fewer free inventory slots. */
	boolean suppliesShort()
	{
		TripTracker t = trip.get();
		// an inventory not read yet is not short
		int food = t == null || !t.foodKnown() ? Integer.MAX_VALUE : t.getFoodCount();
		return food < FOOD_SHORT || freeSlots() <= SLOTS_SHORT;
	}

	private int freeSlots()
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		if (inv == null)
		{
			return 28;
		}
		int used = 0;
		for (Item it : inv.getItems())
		{
			if (it != null && it.getId() > 0)
			{
				used++;
			}
		}
		return Math.max(0, 28 - used);
	}

	private static LocationRecord spot(String name, TravelPoints.Point p)
	{
		LocationRecord r = new LocationRecord();
		r.setName(name);
		r.setX(p.getX());
		r.setY(p.getY());
		r.setPlane(p.getPlane());
		List<Integer> regions = new ArrayList<>();
		regions.add(((p.getX() >> 6) << 8) | (p.getY() >> 6));
		r.setRegions(regions);
		return r;
	}

	private static boolean isBank(int groupId)
	{
		return groupId == InterfaceID.BANKMAIN || groupId == InterfaceID.BANK_DEPOSITBOX;
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded e)
	{
		if (isBank(e.getGroupId()))
		{
			bankOpen = true;
			if (leg == Leg.BANK)
			{
				banked = true;
			}
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed e)
	{
		if (isBank(e.getGroupId()))
		{
			bankOpen = false;
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.LOGIN_SCREEN || e.getGameState() == GameState.HOPPING)
		{
			// keep the leg and what was banked; only the timing starts over
			arrivedAt = 0;
			candidateAt = System.currentTimeMillis();
			bankOpen = false;
		}
	}
}
