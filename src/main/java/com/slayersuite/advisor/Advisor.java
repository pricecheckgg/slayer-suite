package com.slayersuite.advisor;

import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.route.Packed;
import com.slayersuite.route.Planner;
import com.slayersuite.route.RouteService;
import com.slayersuite.route.Router;
import com.slayersuite.route.Transport;
import com.slayersuite.data.LocationRecord;
import com.slayersuite.data.TaskRecord;
import com.slayersuite.data.TravelPoints;
import com.slayersuite.readiness.ReadinessChecker;
import com.slayersuite.task.TaskChanged;
import com.slayersuite.task.TaskTracker;
import com.slayersuite.trip.TripMath;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.callback.ClientThread;
import java.util.HashMap;
import java.util.Map;
import net.runelite.client.ui.overlay.worldmap.WorldMapPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import net.runelite.client.util.ImageUtil;

/**
 * Ranks the task's locations for this account, keeps the chosen destination,
 * pins it on the world map and feeds the on-screen direction hint. It shows
 * the way; it never walks it.
 */
@Slf4j
@Singleton
public class Advisor
{
	private final Client client;
	private final SlayerSuiteConfig config;
	private final TaskTracker tracker;
	private final AccountState account;
	private final TravelData travel;
	private final ReadinessChecker readiness;
	private final WorldMapPointManager mapPoints;
	private final LocationScorer scorer;
	private final EventBus eventBus;
	private final RouteService routes;
	private final LoopGuide loop;
	private final ClientThread clientThread;
	private final TravelPoints points;

	private volatile List<ScoredLocation> ranked = Collections.emptyList();
	@Getter
	private volatile LocationRecord destination;
	@Getter
	private volatile boolean arrived;
	private WorldMapPoint pin;
	private BufferedImage pinImage;
	private long lastBankRefresh;
	private int tick;
	@Setter
	private Runnable listener;

	// Values the side panel reads from the Swing thread; refreshed on the client thread each tick.
	private volatile int cachedDistance = -1;
	private volatile String cachedDirection = "";
	private volatile List<TravelOption> cachedTravel = Collections.emptyList();
	private volatile LocationRecord cachedTravelFor;
	/** The one thing to do next to get to the pin, in words; refreshed each tick on the client thread. */
	@Getter
	private volatile String nextStep = "";
	/** Ticks from where you stood to each of the task's spots, by name, as the router last answered; for travelTicksFor's task. */
	private volatile Map<String, Integer> travelTicks = Collections.emptyMap();
	private volatile String travelTicksFor;
	private volatile boolean rerank;
	/** True while the pin is the plugin's own choice, so a better answer from the router may move it. */
	private boolean autoPinned;
	/**
	 * True while the pin is the one last set through setDestination. The side panel's Go sets it that way and leaves
	 * it so; the plugin's own pins say so with autoPinned right after, and a pin your feet took is not set that way.
	 */
	private boolean pinSetByCall;
	/** The task spot you stood in when the pin was set elsewhere; see {@link #claimsPin}. */
	private LocationRecord stoodIn;
	/** Whether you own a cannon, looked up once a tick and when a route is set: the floor overlay asks every frame. */
	private boolean cannonOwned;
	/** The cannon tile of the spot it was last worked out for; a spot's spawns do not move. */
	private LocationRecord cannonTileFor;
	private WorldPoint cannonTile;

	@Inject
	public Advisor(Client client, SlayerSuiteConfig config, TaskTracker tracker, AccountState account, TravelData travel, ReadinessChecker readiness, WorldMapPointManager mapPoints, EventBus eventBus, RouteService routes, LoopGuide loop, ClientThread clientThread, TravelPoints points)
	{
		this.points = points;
		loop.rankBanksBy(this::roughTicksTo);
		this.eventBus = eventBus;
		this.routes = routes;
		this.loop = loop;
		this.clientThread = clientThread;
		this.client = client;
		this.config = config;
		this.tracker = tracker;
		this.account = account;
		this.travel = travel;
		this.readiness = readiness;
		this.mapPoints = mapPoints;
		this.scorer = new LocationScorer(travel);
	}

	public void reset()
	{
		ranked = Collections.emptyList();
		clearDestination();
	}

	public List<ScoredLocation> ranked()
	{
		return ranked;
	}

	/** Krystilia's tasks live in the Wilderness by definition: never penalise or hide them for it. */
	public boolean wildernessTask()
	{
		com.slayersuite.task.GameTaskTable.GameTask gt = tracker.getGameTask();
		return gt != null && gt.getMasterId() == 7;
	}

	/** Supplies your per-spot rates for a task key; set by the plugin at startup. */
	private volatile java.util.function.Function<String, java.util.Map<String, double[]>> ownRatesSource;

	public void setOwnRatesSource(java.util.function.Function<String, java.util.Map<String, double[]>> source)
	{
		ownRatesSource = source;
	}

	private LocationScorer.Options options()
	{
		LocationScorer.Options o = new LocationScorer.Options();
		o.avoidWilderness = config.avoidWilderness() && !wildernessTask();
		TaskRecord rec = tracker.getRecord();
		java.util.function.Function<String, java.util.Map<String, double[]>> src = ownRatesSource;
		if (rec != null && src != null)
		{
			o.ownRates = src.apply(rec.getKey());
		}
		o.preferCannon = config.preferCannon();
		o.preferMulti = true;
		if (rec != null && rec.getKey() != null && rec.getKey().equals(travelTicksFor))
		{
			o.travelTicks = travelTicks;
		}
		o.remainingKills = tracker.getRemaining();
		o.killsPerHour = tracker.effectiveKph();
		Player me = client.getGameState() == GameState.LOGGED_IN ? client.getLocalPlayer() : null;
		if (me != null)
		{
			WorldPoint wp = me.getWorldLocation();
			o.playerX = wp.getX();
			o.playerY = surfaceY(wp.getY());
		}
		return o;
	}

	/** The ranked list after the panel's filters. */
	public List<ScoredLocation> filtered()
	{
		List<ScoredLocation> out = new ArrayList<>();
		for (ScoredLocation s : ranked)
		{
			LocationRecord l = s.getLocation();
			if (config.filterCannon() && !Boolean.TRUE.equals(l.getCannon()))
			{
				continue;
			}
			if (config.filterMulti() && !Boolean.TRUE.equals(l.getMulticombat()))
			{
				continue;
			}
			if (config.filterSafespot() && !Boolean.TRUE.equals(l.getSafespot()))
			{
				continue;
			}
			if (config.filterNoWilderness() && s.isWilderness() && !wildernessTask())
			{
				continue;
			}
			if (config.hideLocked() && s.isLocked())
			{
				continue;
			}
			out.add(s);
		}
		return out;
	}

	public ScoredLocation best()
	{
		for (ScoredLocation s : filtered())
		{
			if (!s.isLocked())
			{
				return s;
			}
		}
		for (ScoredLocation s : ranked)
		{
			if (!s.isLocked())
			{
				return s;
			}
		}
		return null;
	}

	/** Rank any task's locations for this account (used by the task choice screen). */
	public List<ScoredLocation> rankFor(TaskRecord rec)
	{
		if (rec == null)
		{
			return Collections.emptyList();
		}
		account.beginPass();
		try
		{
			return scorer.rank(rec, account, options());
		}
		finally
		{
			account.endPass();
		}
	}

	public void refresh()
	{
		// one pass over every spot and every teleport of each: what does not differ between them is looked up once
		account.beginPass();
		try
		{
			TaskRecord rec = tracker.getRecord();
			List<ScoredLocation> list = rankNow(rec);
			ranked = Collections.unmodifiableList(list);
			notifyListener();
			requestTravel(rec, list);
		}
		finally
		{
			account.endPass();
		}
	}

	private List<ScoredLocation> rankNow(TaskRecord rec)
	{
		List<ScoredLocation> list = rec == null ? Collections.emptyList() : scorer.rank(rec, account, options());
		// Konar assigns a place with the monster: only spots in that area count, when the dataset knows any of them.
		String area = tracker.getTaskLocation();
		if (area != null && !area.isEmpty() && !list.isEmpty())
		{
			List<ScoredLocation> inArea = new ArrayList<>();
			for (ScoredLocation s : list)
			{
				if (samePlace(area, s.getLocation().getName()))
				{
					inArea.add(s);
				}
			}
			if (!inArea.isEmpty())
			{
				list = inArea;
			}
		}
		return list;
	}

	/** Asks the router how long each spot takes from here, with the teleports you own; the ranking is redone when it answers. Client thread. */
	private void requestTravel(TaskRecord rec, List<ScoredLocation> list)
	{
		if (rec == null || rec.getKey() == null || client.getGameState() != GameState.LOGGED_IN || client.getLocalPlayer() == null)
		{
			return;
		}
		List<RouteService.Target> targets = new ArrayList<>();
		for (ScoredLocation s : list)
		{
			LocationRecord loc = s.getLocation();
			if (loc == null || loc.getName() == null || !loc.hasCoordinates() || s.isLocked())
			{
				continue;
			}
			int plane = loc.getPlane() == null ? 0 : loc.getPlane();
			targets.add(new RouteService.Target(loc.getName(), Packed.of(loc.getX(), loc.getY(), plane), landings(loc)));
		}
		if (targets.isEmpty())
		{
			return;
		}
		final String key = rec.getKey();
		routes.estimate(targets, ticks ->
		{
			travelTicks = ticks;
			travelTicksFor = key;
			rerank = true;
		});
	}

	/** Ranks again with the router's travel times and moves a pin the plugin chose itself to the new best. Client thread. */
	private void rankWithTravel()
	{
		TaskRecord rec = tracker.getRecord();
		if (rec == null || rec.getKey() == null || !rec.getKey().equals(travelTicksFor))
		{
			return;
		}
		account.beginPass();
		try
		{
			ranked = Collections.unmodifiableList(rankNow(rec));
		}
		finally
		{
			account.endPass();
		}
		notifyListener();
		ScoredLocation best = best();
		if (config.autoDestination() && autoPinned && !arrived && best != null && (destination == null || !sameLocation(destination, best.getLocation())))
		{
			setDestination(best.getLocation());
			autoPinned = true;
		}
	}

	/** Loose place-name match: equal, one inside the other, or the same first two words ("Fremennik Slayer Dungeon" and "... Cave"). */
	public static boolean samePlace(String a, String b)
	{
		String na = a.toLowerCase().replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").trim();
		String nb = b.toLowerCase().replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").trim();
		if (na.isEmpty() || nb.isEmpty())
		{
			return false;
		}
		if (na.equals(nb) || (na.length() > 6 && (nb.contains(na) || na.contains(nb))))
		{
			return true;
		}
		String[] wa = na.split(" ");
		String[] wb = nb.split(" ");
		return wa.length >= 2 && wb.length >= 2 && wa[0].equals(wb[0]) && wa[1].equals(wb[1]);
	}

	private void notifyListener()
	{
		Runnable l = listener;
		if (l != null)
		{
			l.run();
		}
	}

	// ---------------------------------------------------------------- destination

	/** Within this many tiles of a spawn pin counts as having arrived. */
	private static final int ARRIVE_TILES = 10;

	/** Distance in tiles from the player to the nearest spawn pin of the location (or its centre), or -1. Client thread. */
	public int tilesToNearestSpawn(LocationRecord loc)
	{
		Player me = client.getLocalPlayer();
		if (loc == null || me == null)
		{
			return -1;
		}
		WorldPoint wp = me.getWorldLocation();
		// a spot with no floor recorded may lie on any floor (some basements are floor 3 in the game)
		if (loc.getPlane() != null && wp.getPlane() != loc.getPlane())
		{
			return -1;
		}
		int best = -1;
		if (loc.getPins() != null)
		{
			for (List<Integer> pin : loc.getPins())
			{
				if (pin == null || pin.size() < 2)
				{
					continue;
				}
				int d = (int) Math.round(Math.hypot(pin.get(0) - wp.getX(), pin.get(1) - wp.getY()));
				if (best < 0 || d < best)
				{
					best = d;
				}
			}
		}
		if (best < 0 && loc.hasCoordinates())
		{
			best = (int) Math.round(Math.hypot(loc.getX() - wp.getX(), loc.getY() - wp.getY()));
		}
		return best;
	}

	private boolean nearSpawn(LocationRecord loc)
	{
		int d = tilesToNearestSpawn(loc);
		return d >= 0 && d <= ARRIVE_TILES;
	}

	/** Within this many ground tiles of a spot counts as having come to it: a dungeon's door can be this far from its spawns. */
	static final int NEARBY_TILES = 120;
	/** The pinned spot must be at least this far away before a nearer spot takes the pin. */
	static final int FAR_TILES = 200;

	/**
	 * Tiles from the point to the spot's nearest pin or its centre, with dungeons folded onto the
	 * ground above them, so a cave mouth is close to the cave below it; -1 without coordinates.
	 */
	static int foldedDistance(LocationRecord loc, WorldPoint wp)
	{
		if (loc == null || wp == null)
		{
			return -1;
		}
		int best = -1;
		if (loc.getPins() != null)
		{
			for (List<Integer> pin : loc.getPins())
			{
				if (pin == null || pin.size() < 2)
				{
					continue;
				}
				int d = (int) Math.round(Math.hypot(pin.get(0) - wp.getX(), surfaceY(pin.get(1)) - surfaceY(wp.getY())));
				if (best < 0 || d < best)
				{
					best = d;
				}
			}
		}
		if (best < 0 && loc.hasCoordinates())
		{
			best = (int) Math.round(Math.hypot(loc.getX() - wp.getX(), surfaceY(loc.getY()) - surfaceY(wp.getY())));
		}
		return best;
	}

	/**
	 * Another spot of the task you have come to (its door, or the ground above it) while the pinned
	 * one is far away: you chose to go there, so the pin follows. Null when the pin should stay.
	 * Not asked for a spot you picked with Go, see {@link #followsYou}. Client thread.
	 */
	private LocationRecord spotAtHand(LocationRecord pinned)
	{
		Player me = client.getLocalPlayer();
		if (me == null)
		{
			return null;
		}
		WorldPoint wp = me.getWorldLocation();
		LocationRecord best = null;
		int bestD = Integer.MAX_VALUE;
		for (ScoredLocation s : ranked)
		{
			LocationRecord loc = s.getLocation();
			if (loc == null || s.isLocked() || Boolean.TRUE.equals(loc.getBoss()) || sameLocation(loc, pinned))
			{
				continue;
			}
			int d = foldedDistance(loc, wp);
			if (d >= 0 && d <= NEARBY_TILES && d < bestD)
			{
				bestD = d;
				best = loc;
			}
		}
		if (best == null)
		{
			return null;
		}
		int pinnedD = foldedDistance(pinned, wp);
		// the pinned spot stays while it is near too, or not clearly further than the one you are at
		if (pinnedD >= 0 && pinnedD <= Math.max(NEARBY_TILES, 2 * bestD))
		{
			return null;
		}
		return best;
	}

	/**
	 * Whether the pin may move to another spot of the task you have come to. A spot you picked with Go stays where
	 * you put it, and so does the loop guide's bank or master; nothing moves once you are there.
	 */
	static boolean followsYou(boolean pickedByHand, boolean arrived, boolean loopOwned)
	{
		return !pickedByHand && !arrived && !loopOwned;
	}

	/** Whether a pin is one you picked yourself in the side panel: set by a call, and neither the plugin's choice nor the loop guide's. */
	static boolean pickedByHand(boolean setByCall, boolean autoPinned, boolean loopOwned)
	{
		return setByCall && !autoPinned && !loopOwned;
	}

	private boolean pickedByHand()
	{
		LocationRecord pinned = destination;
		return pinned != null && pickedByHand(pinSetByCall, autoPinned, loop.owns(pinned));
	}

	/**
	 * Whether the task spot you stand in takes the pin. It does when the pin is elsewhere or there is none, with one
	 * exception: a spot you picked with Go while standing in this one keeps the pin, because you are leaving this
	 * spot then, not arriving at it.
	 */
	static boolean claimsPin(LocationRecord here, LocationRecord pinned, boolean pickedByHand, LocationRecord stoodIn)
	{
		return here != null && !sameLocation(here, pinned) && !(pickedByHand && sameLocation(here, stoodIn));
	}

	/** True while the loop guide is routing you between tasks. */
	public boolean loopActive()
	{
		return !tracker.hasTask() && loop.active();
	}

	/** The loop guide's current leg in words. */
	public String loopText()
	{
		return loop.describe();
	}

	public void setDestination(LocationRecord loc)
	{
		// the spot you stand in while another is pinned is being left; it must not take the pin straight back
		LocationRecord here = tracker.getCurrentLocation();
		stoodIn = loc != null && here != null && !sameLocation(here, loc) && nearSpawn(here) ? here : null;
		autoPinned = false;
		pinSetByCall = true;
		destination = loc;
		arrived = loc != null && nearSpawn(loc);
		updatePin();
		updateRoute();
		notifyListener();
	}

	public void clearDestination()
	{
		destination = null;
		pinSetByCall = false;
		stoodIn = null;
		arrived = false;
		updatePin();
		updateRoute();
		notifyListener();
	}

	/** Gives the built-in router the pinned spot and the teleports that could start the trip, or nothing once you are there. */
	private void updateRoute()
	{
		WorldPoint wp = arrived ? null : destinationPoint();
		WorldPoint cannon = null;
		if (wp != null)
		{
			// a route is set between ticks too: look again, so it ends at the cannon tile when there is one
			cannonOwned = account.ownsCannon();
			cannon = cannonPoint();
		}
		routes.setTarget(cannon != null ? cannon : wp, wp == null ? Collections.emptyList() : landings(destination));
	}

	/** Usable teleports for the spot as landings with a tick cost: a cast or click, more when a bank or spellbook swap comes first. */
	private List<Planner.Landing> landings(LocationRecord loc)
	{
		List<Planner.Landing> out = new ArrayList<>();
		boolean loopTarget = loc != null && loop.owns(loc);
		for (TravelOption o : travelOptions(loc))
		{
			int ticks = landingTicks(o, loopTarget);
			if (ticks >= 0)
			{
				out.add(new Planner.Landing(o.getLabel(), o.getStatus() == null ? "" : o.getStatus(), Packed.of(o.getLanding()[0], o.getLanding()[1], 0), ticks));
			}
		}
		out.addAll(boatLandings());
		// A fairy ring or spirit tree in your house (or the combined tree) reaches every stop of its
		// network: the few stops nearest the spot become landings, home teleport and ride included.
		if (loc != null && loc.hasCoordinates() && account.houseScanned())
		{
			int goal = Packed.of(loc.getX(), loc.getY(), loc.getPlane() == null ? 0 : loc.getPlane());
			int home = account.canTeleportHome() ? 18 : 60;
			if (account.hasHouseFacility("fairy ring") && account.fairyRingsUsable())
			{
				out.addAll(houseLandings("House fairy ring", Transport.Kind.FAIRY_RING, goal, home + 5));
			}
			if (account.hasHouseFacility("spirit tree") && account.questFinished("TREE_GNOME_VILLAGE"))
			{
				out.addAll(houseLandings("House spirit tree", Transport.Kind.SPIRIT_TREE, goal, home + 6));
			}
		}
		return out;
	}

	/**
	 * Ticks to use a teleport before the walk from where it lands, or -1 when it is no landing to plan with. On the way
	 * to a bank or a Slayer master there is no bank to fetch an item from first, so only what you carry, cast or have
	 * at home counts there.
	 */
	static int landingTicks(TravelOption o, boolean loopTarget)
	{
		if (o == null || !o.isUsable() || o.getLanding() == null)
		{
			return -1;
		}
		String label = o.getLabel() == null ? "" : o.getLabel();
		if (label.startsWith("Fairy ring") || label.equalsIgnoreCase("Spirit tree"))
		{
			// rings and trees are stops you walk to; the planner rides them from the nearest stop
			return -1;
		}
		String st = o.getStatus() == null ? "" : o.getStatus();
		if (st.startsWith("in bank") || st.startsWith("seen in your bank"))
		{
			return loopTarget ? -1 : 90;
		}
		if (st.startsWith("needs the"))
		{
			return loopTarget ? -1 : 120;
		}
		if (st.startsWith("in your house"))
		{
			return st.contains("no quick way") ? 60 : 18;
		}
		return 10;
	}

	/**
	 * Teleport to Boat lands at the mooring point where your boat lies, when the boat has a greater teleport focus. One
	 * landing for each such boat, as long as you carry the tablet or a cape that casts it, or can cast the spell.
	 */
	private List<Planner.Landing> boatLandings()
	{
		List<Planner.Landing> out = new ArrayList<>();
		List<Integer> docks = account.boatDocks();
		if (docks.isEmpty())
		{
			return out;
		}
		String how;
		String status = "carried";
		if (carries("Teleport to boat"))
		{
			how = "Teleport to Boat tablet";
		}
		else if (carries("Sailing cape"))
		{
			how = "Sailing cape: Teleport to Boat";
		}
		else if (carries("Max cape"))
		{
			how = "Max cape: Teleport to Boat";
		}
		else if (account.skillLevel("MAGIC") >= BOAT_SPELL_MAGIC && account.questFinished("PANDEMONIUM") && account.spellbook() == 0)
		{
			how = "Teleport to Boat";
			status = "spell";
		}
		else
		{
			return out;
		}
		for (int dock : docks)
		{
			TravelPoints.Mooring m = points.mooring(dock);
			if (m != null)
			{
				out.add(new Planner.Landing(how, status, Packed.of(m.getX(), m.getY(), m.getPlane()), 10));
			}
		}
		return out;
	}

	/** Teleport to Boat is a standard spell at this Magic level, after Pandemonium. */
	private static final int BOAT_SPELL_MAGIC = 67;

	/** In the inventory or worn, by the start of its name. */
	private boolean carries(String itemName)
	{
		return readiness.carries(itemName);
	}

	/**
	 * A rough count of ticks from here to a bank: on foot in a straight line, or from where a teleport you carry, cast or
	 * have at home lands, your boat included. Only for putting banks in order; the router plans the real way to the one
	 * that wins. Client thread.
	 */
	int roughTicksTo(TravelPoints.Point bank)
	{
		Player me = client.getLocalPlayer();
		if (me == null || bank == null)
		{
			return Integer.MAX_VALUE;
		}
		WorldPoint wp = me.getWorldLocation();
		int best = LoopGuide.runTicks(TravelPoints.distance(bank, wp.getX(), wp.getY()));
		if (roughLandingsTick != tick || roughLandings == null)
		{
			List<int[]> l = new ArrayList<>();
			TravelData.Entry e = travel.find("Loop travel");
			if (e != null)
			{
				for (TravelOption o : optionsOf(e))
				{
					int ticks = landingTicks(o, true);
					if (ticks >= 0)
					{
						l.add(new int[]{o.getLanding()[0], o.getLanding()[1], ticks});
					}
				}
			}
			for (Planner.Landing b : boatLandings())
			{
				l.add(new int[]{Packed.x(b.tile), Packed.y(b.tile), b.ticks});
			}
			roughLandings = l;
			roughLandingsTick = tick;
		}
		for (int[] l : roughLandings)
		{
			best = Math.min(best, l[2] + LoopGuide.runTicks(TravelPoints.distance(bank, l[0], l[1])));
		}
		return best;
	}

	private List<int[]> roughLandings;
	private int roughLandingsTick = -1;

	/**
	 * Whether the card should lead with the teleport instead of the walk the chevrons show: it must save a quarter of
	 * the trip and at least fifteen seconds, or the walk is the simpler thing to say.
	 */
	static boolean teleportFirst(int savedTicks, int walkTicks)
	{
		return savedTicks >= 25 && savedTicks * 4 >= walkTicks;
	}

	private List<Planner.Landing> houseLandings(String label, Transport.Kind kind, int goal, int ticks)
	{
		List<Transport> stops = new ArrayList<>(routes.stops(kind));
		stops.sort(java.util.Comparator.comparingInt(s -> Math.max(Math.abs(Packed.x(s.origin) - Packed.x(goal)), Math.abs(surfaceY(Packed.y(s.origin)) - surfaceY(Packed.y(goal))))));
		List<Planner.Landing> out = new ArrayList<>();
		for (int i = 0; i < stops.size() && i < 6; i++)
		{
			String where = stops.get(i).display.replace(" ", "");
			out.add(new Planner.Landing(label + (where.isEmpty() ? "" : " to " + where), "in your house", stops.get(i).origin, ticks));
		}
		return out;
	}

	/** Words for the next move: use a teleport you own, or walk. Client thread. */
	private String computeNextStep(LocationRecord dest)
	{
		if (dest == null)
		{
			return "";
		}
		if (arrived)
		{
			return "You are there";
		}
		Player me0 = client.getLocalPlayer();
		if (me0 != null && dest.getPlane() != null && me0.getWorldLocation().getPlane() != dest.getPlane() && inRegionOf(dest)
			&& foldedDistance(dest, me0.getWorldLocation()) >= 0 && foldedDistance(dest, me0.getWorldLocation()) <= 25)
		{
			// right place, wrong floor: the floor path and the tile distance cannot say this
			int up = dest.getPlane() - me0.getWorldLocation().getPlane();
			return (up > 0 ? "Go up " : "Go down ") + Math.abs(up) + (Math.abs(up) == 1 ? " floor" : " floors") + " to " + floorName(dest.getPlane()) + "; the spawns are there";
		}
		int dist = distanceFromPlayer();
		String dir = directionFromPlayer();
		WorldPoint dp = guidePoint();
		if (me0 != null && dp != null && dist >= 0 && dist <= 60 && underground(dp.getY()) != underground(me0.getWorldLocation().getY()))
		{
			return underground(dp.getY()) ? "Go down into " + dest.getName() + "; the entrance is within " + Math.max(dist, 5) + " tiles " + dir
				: "Come up to the surface; " + dest.getName() + " is " + Math.max(dist, 5) + " tiles " + dir + " from here";
		}
		int toSpawn = tilesToNearestSpawn(dest);
		if (toSpawn >= 0 && toSpawn < dist)
		{
			dist = toSpawn;
		}
		if (dist < 0)
		{
			return "";
		}
		Player me = client.getLocalPlayer();
		WorldPoint here = me == null ? null : me.getWorldLocation();
		TravelOption best = null;
		for (TravelOption o : cachedTravel)
		{
			if (o.isUsable())
			{
				best = o;
				break;
			}
		}
		// Already close to where the best teleport lands, or close to the spot itself: walk.
		boolean nearLanding = best != null && best.getLanding() != null && here != null
			&& Math.hypot(best.getLanding()[0] - here.getX(), best.getLanding()[1] - here.getY()) < 40;
		// The built-in plan knows the real walk, doors, stairs and caves included, and whether a teleport beats it.
		Planner.Plan plan = routes.plan();
		if (plan != null && !plan.reached() && detached() && dist >= 0 && dist <= 60)
		{
			return "The way in from here is not in the map yet: use the entrance once and it is learned";
		}
		if (plan != null && plan.reached())
		{
			int walk = routes.remainingTiles();
			List<Router.Step> steps = routes.remainingSteps();
			String rest;
			if (!steps.isEmpty())
			{
				Router.Step s = steps.get(0);
				int to = Math.max(0, s.index - routes.from());
				int after = walk - to;
				rest = (to <= 1 ? "" : "walk " + to + " tiles, then ") + s.transport.label() + (after > 1 ? ", then " + TripMath.formatK(after) + " more" : "");
			}
			else
			{
				rest = walk <= 1 ? "you are there" : "walk " + TripMath.formatK(walk) + " tiles";
				if (cannonPoint() != null)
				{
					rest += walk <= 1 ? ": set the cannon here" : " and set the cannon at the marked tile";
				}
			}
			String time = plan.ticks > 0 ? " (about " + TaskTracker.formatDuration(plan.ticks * 600L) + ")" : "";
			if (plan.teleport != null && !routes.onRoute())
			{
				String how = plan.teleport.label.replace("House: ", "house ");
				String where = plan.teleport.status.startsWith("in bank") || plan.teleport.status.startsWith("seen") ? " (it is in your bank)"
					: plan.teleport.status.startsWith("needs") ? " (" + plan.teleport.status + ")" : "";
				return "Use " + how + where + ", then " + rest + time;
			}
			String quicker = "";
			if (plan.teleport != null && routes.showingWalk() && teleportFirst(plan.walkTicks() - plan.ticks, plan.walkTicks()))
			{
				// clearly quicker than the walk the chevrons show: say the teleport, and what it saves
				String how = plan.teleport.label.replace("House: ", "house ");
				return "Use " + how + ": about " + TaskTracker.formatDuration((plan.walkTicks() - plan.ticks) * 600L) + " quicker than the "
					+ TripMath.formatK(walk) + "-tile walk the chevrons show";
			}
			if (plan.teleport != null && routes.showingWalk())
			{
				int saved = plan.walkTicks() - plan.ticks;
				quicker = " (" + plan.teleport.label.replace("House: ", "house ") + " is about " + TaskTracker.formatDuration(Math.max(1, saved) * 600L) + " quicker)";
				time = "";
			}
			return Character.toUpperCase(rest.charAt(0)) + rest.substring(1) + (steps.isEmpty() && walk > 1 ? "; follow the chevrons" : "") + time + quicker;
		}
		if (dist <= config.floorPathMaxDistance() || nearLanding)
		{
			return "Walk " + TripMath.formatK(dist) + " tiles " + dir + (dist <= config.floorPathMaxDistance() ? "; follow the arrow" : "");
		}
		if (best != null)
		{
			String how = best.getLabel().replace("House: ", "house ");
			String where = best.getStatus().equals("in bank") ? " (it is in your bank)" : best.getStatus().startsWith("needs") ? " (" + best.getStatus() + ")" : "";
			return "Use " + how + where + ", then " + (best.getHops() <= 1 ? "you are there" : best.getHops() == 2 ? "a short run" : "a long run");
		}
		return "Head " + dir + ", " + TripMath.formatK(dist) + " tiles; no teleport you own";
	}

	/** True when one of the loaded map squares belongs to the location. */
	private boolean inRegionOf(LocationRecord loc)
	{
		net.runelite.api.WorldView wv = client.getTopLevelWorldView();
		int[] regions = wv == null ? null : wv.getMapRegions();
		if (regions == null)
		{
			return false;
		}
		for (int r : regions)
		{
			if (loc.coversRegion(r))
			{
				return true;
			}
		}
		return false;
	}

	private static String floorName(int plane)
	{
		switch (plane)
		{
			case 0: return "the ground floor";
			case 1: return "the first floor";
			case 2: return "the second floor";
			default: return "floor " + plane;
		}
	}

	private void updatePin()
	{
		if (pin != null)
		{
			mapPoints.remove(pin);
			pin = null;
		}
		LocationRecord loc = destination;
		if (loc == null || !loc.hasCoordinates() || arrived)
		{
			return;
		}
		if (pinImage == null)
		{
			try
			{
				BufferedImage raw = ImageUtil.loadImageResource(Advisor.class, "/com/slayersuite/icon.png");
				pinImage = raw == null ? null : ImageUtil.resizeImage(raw, 20, 20);
			}
			catch (RuntimeException e)
			{
				pinImage = null;
			}
		}
		WorldMapPoint.WorldMapPointBuilder<?, ?> b = WorldMapPoint.builder()
			.worldPoint(destinationPoint())
			.name(loc.getName())
			.tooltip("Slayer Suite: " + loc.getName())
			.snapToEdge(true)
			.jumpOnClick(true);
		if (pinImage != null)
		{
			b.image(pinImage);
		}
		pin = b.build();
		mapPoints.add(pin);
	}

	public WorldPoint destinationPoint()
	{
		LocationRecord loc = destination;
		if (loc == null || !loc.hasCoordinates())
		{
			return null;
		}
		int plane = loc.getPlane() == null ? 0 : loc.getPlane();
		return new WorldPoint(loc.getX(), loc.getY(), plane);
	}

	public static boolean sameLocation(LocationRecord a, LocationRecord b)
	{
		return a != null && b != null && a.getName() != null && a.getName().equals(b.getName());
	}

	/** Last distance computed on the client thread; safe to read from Swing. */
	public int cachedDistance()
	{
		return cachedDistance;
	}

	public String cachedDirection()
	{
		return cachedDirection;
	}

	/** Travel options for the pinned (or best) spot, computed on the client thread; safe to read from Swing. */
	public List<TravelOption> cachedTravelOptions(LocationRecord loc)
	{
		LocationRecord f = cachedTravelFor;
		return f != null && loc != null && sameLocation(f, loc) ? cachedTravel : Collections.emptyList();
	}

	/** Beyond this, a spot's coordinates lie in a detached map area and its travel landing guides instead. */
	private static final int DETACHED_TILES = 400;

	/**
	 * Where the compass and the floor line point: the spot itself, or its travel landing when the
	 * spot's coordinates sit in a detached map area (some dungeons are stored far from the ground
	 * they are entered from). The router always gets the spot itself.
	 */
	public WorldPoint guidePoint()
	{
		WorldPoint dest = destinationPoint();
		LocationRecord loc = destination;
		if (dest == null || loc == null)
		{
			return dest;
		}
		int[] anchor = travel.anchor(loc.getName());
		if (anchor == null)
		{
			return dest;
		}
		double away = Math.hypot(anchor[0] - dest.getX(), surfaceY(anchor[1]) - surfaceY(dest.getY()));
		return away > DETACHED_TILES ? new WorldPoint(anchor[0], anchor[1], 0) : dest;
	}

	/**
	 * Where to set the cannon at the pinned spot: the tile covering the most spawns within its
	 * reach, when you own one, prefer cannon spots, the spot allows a cannon and the monsters are
	 * not immune. Null otherwise. The floor overlay asks every frame, so nothing here walks the
	 * bank or the spawns: owning a cannon is read from the last tick's answer and the tile is kept
	 * for the spot. Client thread.
	 */
	public WorldPoint cannonPoint()
	{
		LocationRecord loc = destination;
		if (loc == null || !cannonOwned || !cannonSuits(loc, config.preferCannon(), tracker.getRecord()))
		{
			return null;
		}
		if (cannonTileFor != loc)
		{
			int[] tile = loc.cannonTile();
			cannonTile = tile == null ? null : new WorldPoint(tile[0], tile[1], loc.getPlane() == null ? 0 : loc.getPlane());
			cannonTileFor = loc;
		}
		return cannonTile;
	}

	/** Whether a cannon belongs at the spot at all, before asking if you own one: the spot allows it, you prefer cannon spots, and the monsters are neither immune nor too weak to be worth one. */
	static boolean cannonSuits(LocationRecord loc, boolean preferCannon, com.slayersuite.data.TaskRecord rec)
	{
		return loc != null && preferCannon && Boolean.TRUE.equals(loc.getCannon())
			&& (rec == null || !(rec.cannonImmune() || rec.cannonWorth() < 0.3));
	}

	/** True when the spot is guided by its travel landing rather than its own coordinates. */
	public boolean detached()
	{
		WorldPoint dest = destinationPoint();
		WorldPoint guide = guidePoint();
		return dest != null && guide != null && !guide.equals(dest);
	}

	/** Distance in tiles from the player to the destination, ignoring plane; -1 when unknown. Client thread only. */
	public int distanceFromPlayer()
	{
		WorldPoint dest = guidePoint();
		Player me = client.getLocalPlayer();
		if (dest == null || me == null)
		{
			return -1;
		}
		WorldPoint wp = me.getWorldLocation();
		return (int) Math.round(Math.hypot(dest.getX() - wp.getX(), surfaceY(dest.getY()) - surfaceY(wp.getY())));
	}

	/** Dungeons are stored 6400 tiles north of the ground above them; fold that away for distances and headings. */
	static int surfaceY(int y)
	{
		return y >= 6400 ? y - 6400 : y;
	}

	private static boolean underground(int y)
	{
		return y >= 6400;
	}

	/** Eight-point compass direction from the player to the destination. */
	public String directionFromPlayer()
	{
		WorldPoint dest = guidePoint();
		Player me = client.getLocalPlayer();
		if (dest == null || me == null)
		{
			return "";
		}
		WorldPoint wp = me.getWorldLocation();
		return compass(dest.getX() - wp.getX(), surfaceY(dest.getY()) - surfaceY(wp.getY()));
	}

	static String compass(int dx, int dy)
	{
		if (dx == 0 && dy == 0)
		{
			return "here";
		}
		double ang = Math.toDegrees(Math.atan2(dx, dy)); // 0 = north, clockwise
		if (ang < 0)
		{
			ang += 360;
		}
		String[] names = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
		return names[(int) Math.round(ang / 45.0) % 8];
	}

	/** The ranked entry for the destination, if any. */
	public ScoredLocation destinationScore()
	{
		LocationRecord d = destination;
		if (d == null)
		{
			return null;
		}
		for (ScoredLocation s : ranked)
		{
			if (sameLocation(s.getLocation(), d))
			{
				return s;
			}
		}
		return null;
	}

	/** Every known way to a location, with whether the account can use it right now. */
	public List<TravelOption> travelOptions(LocationRecord loc)
	{
		List<TravelOption> out = new ArrayList<>();
		TravelData.Entry e = loc == null ? null : travel.find(loc.getName());
		if (e == null && loc != null && loop.owns(loc))
		{
			// a bank or a Slayer master: every teleport you own is a candidate, the planner weighs them
			e = travel.find("Loop travel");
		}
		if (e == null)
		{
			return out;
		}
		return optionsOf(e);
	}

	/** The teleports one travel entry lists, each with whether this account can use it now. */
	private List<TravelOption> optionsOf(TravelData.Entry e)
	{
		List<TravelOption> out = new ArrayList<>();
		for (TravelData.Teleport t : e.getTeleports())
		{
			boolean usable;
			String status;
			int hops = t.getHops();
			if (t.getPoh() != null)
			{
				boolean jewellery = t.getItem() != null && t.getPoh().equalsIgnoreCase("Jewellery Box");
				usable = jewellery ? account.jewelleryBoxCovers(t.getItem()) : account.hasHouseFacility(t.getPoh());
				if (!account.houseScanned())
				{
					status = "house not scanned yet";
				}
				else if (!usable)
				{
					status = "not in your house";
				}
				else if (!account.canTeleportHome())
				{
					hops += 1;
					status = "in your house (no quick way home)";
				}
				else
				{
					status = "in your house";
				}
			}
			else if (t.getItem() != null && t.getItem().equalsIgnoreCase("Spirit tree"))
			{
				boolean trees = account.questFinished("TREE_GNOME_VILLAGE");
				boolean thisTree = t.getQuest() == null || account.questStarted(t.getQuest());
				usable = trees && thisTree;
				status = !trees ? "needs Tree Gnome Village" : !thisTree ? "needs " + LocationScorer.pretty(t.getQuest()) + " started" : "spirit tree";
			}
			else if (t.getItem() != null)
			{
				if (readiness.carries(t.getItem()))
				{
					usable = true;
					status = "carried";
				}
				else if (readiness.banked(t.getItem()))
				{
					usable = true;
					status = "in bank";
				}
				else if (readiness.owns(t.getItem()))
				{
					usable = true;
					status = "seen in your bank before";
				}
				else
				{
					usable = false;
					status = readiness.anythingRemembered() ? "not owned" : "not seen yet (open your bank)";
				}
			}
			else if (t.getFairy() != null)
			{
				usable = account.fairyRingsUsable();
				status = usable ? "fairy rings" : "fairy rings locked (Fairytale II + staff)";
			}
			else if (t.getSpell() != null)
			{
				int magic = account.skillLevel("MAGIC");
				if (t.getQuest() != null && !account.questFinished(t.getQuest()))
				{
					usable = false;
					status = "needs " + LocationScorer.pretty(t.getQuest());
				}
				else if (t.getLevel() > 0 && magic >= 0 && magic < t.getLevel())
				{
					usable = false;
					status = "needs " + t.getLevel() + " Magic (you have " + magic + ")";
				}
				else
				{
					int book = LocationScorer.bookIndex(t.getBook());
					int have = account.spellbook();
					usable = true;
					if (book >= 0 && have >= 0 && have != book)
					{
						hops += 1;
						status = "needs the " + t.getBook() + " spellbook";
					}
					else
					{
						status = "spell";
					}
				}
			}
			else
			{
				continue;
			}
			out.add(new TravelOption(t.label(), hops, usable, status, TravelData.landing(t, e)));
		}
		out.sort((a, b) ->
		{
			if (a.isUsable() != b.isUsable())
			{
				return a.isUsable() ? -1 : 1;
			}
			return Integer.compare(a.getHops(), b.getHops());
		});
		return out;
	}

	// ---------------------------------------------------------------- events

	@Subscribe
	public void onTaskChanged(TaskChanged e)
	{
		if (e.getNewName() == null)
		{
			ranked = Collections.emptyList();
			clearDestination();
			return;
		}
		travelTicks = Collections.emptyMap();
		travelTicksFor = null;
		refresh();
		ScoredLocation best = best();
		LocationRecord bank = loop.assigned(!readiness.requiredMissing().isEmpty());
		if (bank != null)
		{
			// the master-first order: the bank for this task comes before its spot
			setDestination(bank);
			autoPinned = true;
		}
		else if (config.autoDestination())
		{
			setDestination(best == null ? null : best.getLocation());
			autoPinned = best != null;
		}
		else
		{
			clearDestination();
		}
		if (config.advisorChat() && best != null && client.getGameState() == GameState.LOGGED_IN)
		{
			String hint = "";
			if (!readiness.anythingRemembered() && !account.houseScanned())
			{
				hint = " Open your bank and stand in your house once so I know your teleports.";
			}
			else if (!readiness.anythingRemembered())
			{
				hint = " Open your bank once so I know your jewellery and tablets.";
			}
			else if (!account.houseScanned())
			{
				hint = " Stand in your house once so I know its portals.";
			}
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "<col=00a0ff>Slayer Suite:</col> Best spot for you: " + best.getLocation().getName()
				+ (best.getReasons().isEmpty() ? "" : " (" + String.join(", ", best.getReasons()) + ")") + "." + hint, null);
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		if (e.getContainerId() == InventoryID.BANK && tracker.hasTask())
		{
			long now = System.currentTimeMillis();
			if (now - lastBankRefresh > 5_000L)
			{
				lastBankRefresh = now;
				refresh();
			}
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged e)
	{
		if (!SlayerSuiteConfig.GROUP.equals(e.getGroup()) || e.getKey() == null)
		{
			return;
		}
		String k = e.getKey();
		if (k.startsWith("filter") || k.equals("hideLocked") || k.equals("avoidWilderness") || k.equals("preferCannon"))
		{
			// the settings panel posts this on its own thread; ranking asks the router and the game state
			clientThread.invokeLater(this::refresh);
		}
	}

	@Subscribe
	public void onGameTick(GameTick t)
	{
		cannonOwned = account.ownsCannon();
		routes.setFairyRingsUsable(account.fairyRingsUsable());
		if (rerank)
		{
			rerank = false;
			rankWithTravel();
		}
		if (!tracker.hasTask())
		{
			LocationRecord want = loop.tick(arrived && destination != null && loop.owns(destination));
			if (want != destination)
			{
				if (want == null)
				{
					clearDestination();
				}
				else
				{
					setDestination(want);
				}
			}
		}
		else if (loop.bankingForTask())
		{
			if (destination == null || !loop.owns(destination))
			{
				// you pinned something else, or walked into one of the task's spots
				loop.dropTaskLeg();
			}
			else
			{
				LocationRecord want = loop.tickTask(arrived);
				if (want == null)
				{
					// banked: on to the spot
					ScoredLocation best = best();
					if (config.autoDestination() && best != null)
					{
						setDestination(best.getLocation());
						autoPinned = true;
					}
					else
					{
						clearDestination();
					}
				}
				else if (want != destination)
				{
					setDestination(want);
				}
			}
		}
		LocationRecord focus = destination;
		if (focus == null)
		{
			ScoredLocation b = best();
			focus = b == null ? null : b.getLocation();
		}
		if (focus != null)
		{
			if (destination != null)
			{
				cachedDistance = distanceFromPlayer();
				cachedDirection = directionFromPlayer();
			}
			else
			{
				cachedDistance = -1;
				cachedDirection = "";
			}
			if (cachedTravelFor == null || !sameLocation(cachedTravelFor, focus) || tick % 10 == 0)
			{
				cachedTravel = travelOptions(focus);
				cachedTravelFor = focus;
			}
			nextStep = destination != null ? computeNextStep(destination) : "";
			if (!nextStep.isEmpty() && loop.bankingForTask() && loop.owns(destination))
			{
				nextStep = loop.describe() + ". " + nextStep;
			}
		}
		else
		{
			cachedDistance = -1;
			cachedDirection = "";
			cachedTravel = Collections.emptyList();
			cachedTravelFor = null;
			nextStep = "";
		}
		if (++tick % 5 != 0)
		{
			return;
		}
		if (ranked.isEmpty() && tracker.getRecord() != null)
		{
			refresh();
		}
		LocationRecord here = tracker.getCurrentLocation();
		if (stoodIn != null && (!sameLocation(here, stoodIn) || tilesToNearestSpawn(stoodIn) < 0 || tilesToNearestSpawn(stoodIn) > ARRIVE_TILES * 3))
		{
			// well away from the spot you were in when you pinned another: coming back to it is arriving again
			stoodIn = null;
		}
		if (here != null && nearSpawn(here) && claimsPin(here, destination, pickedByHand(), stoodIn))
		{
			// you reached one of the task's spots, pinned or not: that is the destination now
			destination = here;
			arrived = true;
			autoPinned = false;
			pinSetByCall = false;
			stoodIn = null;
			updatePin();
			updateRoute();
			notifyListener();
		}
		LocationRecord pinned = destination;
		if (pinned != null && followsYou(pickedByHand(), arrived, loop.owns(pinned)))
		{
			LocationRecord atHand = spotAtHand(pinned);
			if (atHand != null)
			{
				// standing at the way into another of the task's spots: that is where you are going
				destination = atHand;
				arrived = nearSpawn(atHand);
				autoPinned = false;
				pinSetByCall = false;
				stoodIn = null;
				updatePin();
				updateRoute();
				notifyListener();
			}
		}
		LocationRecord d = destination;
		if (d != null)
		{
			boolean near = nearSpawn(d);
			if (near && !arrived)
			{
				arrived = true;
				updatePin();
				updateRoute();
				notifyListener();
			}
			else if (!near && arrived && tilesToNearestSpawn(d) > ARRIVE_TILES * 3)
			{
				// wandered well away from the spawns again: guide back
				arrived = false;
				updatePin();
				updateRoute();
				notifyListener();
			}
		}
	}
}
