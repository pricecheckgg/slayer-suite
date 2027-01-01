package com.slayersuite.route;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.inject.Inject;
import javax.inject.Singleton;
import com.slayersuite.SlayerSuiteConfig;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.client.eventbus.Subscribe;

/**
 * Keeps a plan from you to the pinned spot: walk, or teleport first and walk from the landing.
 * The map and the transport tables load once on a background thread, searches run there too,
 * and each tick the route is trimmed to where you stand or the plan is remade when you have
 * left it. Which transports you may use is decided on the client thread from your levels,
 * quests and var values, and refreshed every minute.
 *
 * A search can look at more than a million tiles, so ReplanPolicy decides when one is worth it:
 * while slaying mode is quiet (you skill or boss with a task) the plan is only kept roughly
 * current, a search that found no way is not repeated from the same place, and a client that
 * runs out of memory gets smaller searches instead of the same failure every second.
 *
 * Searches write into buffers that belong to the search thread and are used again from one search
 * to the next; see SearchThread and SearchBuffers. Before each search SearchBudget sizes it to the
 * heap that is free, so a client short of memory gets a smaller search or none, not a failure.
 */
@Slf4j
@Singleton
public class RouteService
{
	/** Tiles a search may look at: fewer on a small heap. */
	private static final int MAX_EXPANSIONS = SearchBudget.cap(Runtime.getRuntime().maxMemory());
	private static final long SEARCH_BUDGET_NANOS = 4_000_000_000L;
	/**
	 * The search thread ends after this long without a search, and the buffers it owns go with it.
	 * A minute more than the wait after a search that found no way, so the search that follows
	 * such a one, the largest there is, finds its buffers still there.
	 */
	private static final long IDLE_RELEASE_MS = ReplanPolicy.NO_WAY_GAP_MS + 60_000L;
	private static final int OFF_ROUTE_TILES = 2;
	/** After a search ran out of memory: tiles a search may look at for the next while, a tenth of a full one. */
	private static final int LOW_MEMORY_EXPANSIONS = 150_000;
	private static final long LOW_MEMORY_MS = 10 * 60_000L;
	/** When even the small search runs out of memory, routing rests this long. */
	private static final long MEMORY_PAUSE_MS = 5 * 60_000L;
	/** An estimate batch for the same spots from about the same place is good for this long. */
	private static final long ESTIMATE_FRESH_MS = 5 * 60_000L;
	/** A batch that ran out of time or room left spots without a cost: it is good for this long only. */
	private static final long ESTIMATE_CUT_FRESH_MS = 30_000L;
	private static final int SNAPSHOT_EVERY_TICKS = 100;

	private final Client client;
	private final SlayerSuiteConfig config;
	/**
	 * Whether the route is being shown. The plugin hands this over in startUp: asking the injector for slaying mode
	 * here would close a loop (routes, slaying mode, readiness, advisor, routes) and the plugin would not load.
	 */
	private volatile java.util.function.BooleanSupplier guideSource = () -> true;
	/** The search thread. Every start makes a new one when the last was shut down: stopping the plugin ends it for good. */
	private volatile ExecutorService executor;
	/** Counts the searches asked for and the pins set. A search publishes only while its number is still the latest. */
	private final AtomicInteger generation = new AtomicInteger();
	/** Held while the plan, the route and your place on it are written, so the tick and a search never write across each other. */
	private final Object publishing = new Object();
	/** True while the map is being loaded, so it is not queued a second time. */
	private final AtomicBoolean loading = new AtomicBoolean();
	/** After the load ran out of memory: not before this. */
	private volatile long loadAfterMs;
	/** True from the login screen or a world hop until you are back in the world. A scene load alone is neither. */
	private volatile boolean away;
	private final ReplanPolicy policy = new ReplanPolicy();

	private volatile WorldMap map;
	private volatile TransportTable table;
	/** Transports learned before the tables were ready, applied once they are. */
	private final List<Transport> extra = Collections.synchronizedList(new ArrayList<>());
	private volatile boolean loadFailed;
	private volatile Set<Transport> usable = Collections.emptySet();
	private volatile Planner.Plan plan;
	private volatile Router.Route route;
	private volatile int from;
	private volatile boolean onRoute;
	/** True while the chevrons follow the plain walk although the plan names a quicker teleport. */
	private volatile boolean showingWalk;
	private volatile WorldPoint target;
	private volatile List<Planner.Landing> landings = Collections.emptyList();
	private volatile Future<?> pending;
	private volatile Future<?> estimating;
	/** The route is being shown: slaying mode is on. Otherwise the plan is only kept roughly current. */
	private boolean guiding;
	private volatile long lowMemoryUntilMs;
	private volatile boolean memoryWarned;
	private volatile boolean headroomWarned;
	private long estimateSignature;
	private volatile long estimateAtMs;
	private volatile Map<String, Integer> estimateResult;
	private volatile java.util.function.Consumer<Map<String, Integer>> estimateDone;
	private int tick;
	private int snapshotTick = -1;
	private volatile boolean fairyRings;
	private int lastTile = Integer.MIN_VALUE;
	/** The tick you logged in; the first snapshot after login is retaken once the game has sent your quest and var state. */
	private int loginTick = -1;

	@Inject
	public RouteService(Client client, SlayerSuiteConfig config)
	{
		this.client = client;
		this.config = config;
	}

	/** Where to ask whether the route is being shown. Until this is set, it always is. */
	public void guideWhen(java.util.function.BooleanSupplier source)
	{
		guideSource = source == null ? () -> true : source;
	}

	/** Starts the search thread and the loading of the map; cheap to call again. */
	public void start()
	{
		ExecutorService ex = executor;
		if (ex == null || ex.isShutdown())
		{
			synchronized (this)
			{
				ex = executor;
				if (ex == null || ex.isShutdown())
				{
					executor = SearchThread.executor(IDLE_RELEASE_MS);
				}
			}
		}
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			away = true;
		}
		if (map == null && !loadFailed && System.currentTimeMillis() >= loadAfterMs && loading.compareAndSet(false, true))
		{
			Future<?> queued = submit(() ->
			{
				try
				{
					long t0 = System.currentTimeMillis();
					WorldMap m = WorldMap.load();
					TransportTable t = TransportTable.load();
					synchronized (extra)
					{
						if (!extra.isEmpty())
						{
							t = t.withAdded(new ArrayList<>(extra));
						}
					}
					table = t;
					map = m;
					log.debug("Slayer Suite: routing data ready in {} ms ({} regions, {} transports)", System.currentTimeMillis() - t0, m.regionCount(), t.size());
				}
				catch (RuntimeException e)
				{
					loadFailed = true;
					log.warn("Slayer Suite: routing data could not be loaded", e);
				}
				catch (OutOfMemoryError e)
				{
					// the client is short of memory right now: later, not again every few ticks
					loadAfterMs = System.currentTimeMillis() + MEMORY_PAUSE_MS;
					log.warn("Slayer Suite: no memory to load the routing data; it is tried again in a few minutes");
				}
				catch (Error e)
				{
					// unseen otherwise: a task's error ends in its Future, which nobody reads
					loadFailed = true;
					log.warn("Slayer Suite: routing data could not be loaded", e);
				}
				finally
				{
					loading.set(false);
				}
			});
			if (queued == null)
			{
				loading.set(false);
			}
		}
	}

	public void stop()
	{
		ExecutorService ex = executor;
		if (ex != null)
		{
			ex.shutdownNow();
		}
		synchronized (publishing)
		{
			// a search still running may not publish into a service that has been stopped
			generation.incrementAndGet();
			plan = null;
			route = null;
			target = null;
			from = 0;
			onRoute = false;
			showingWalk = false;
		}
		// work the stopped thread never ran is never done: forgotten here, or the next start would wait on it for ever
		pending = null;
		estimating = null;
		estimateResult = null;
		estimateDone = null;
		loading.set(false);
	}

	/** Hands work to the search thread; null when the service was stopped meanwhile. */
	private Future<?> submit(Runnable work)
	{
		ExecutorService ex = executor;
		if (ex == null)
		{
			return null;
		}
		try
		{
			return ex.submit(work);
		}
		catch (RejectedExecutionException e)
		{
			return null;
		}
	}

	/** Searches asked for and pins set so far. */
	int searches()
	{
		return generation.get();
	}

	/** Drops the plan and the route; the pin stays. */
	private void forget()
	{
		synchronized (publishing)
		{
			plan = null;
			route = null;
			onRoute = false;
		}
	}

	public boolean ready()
	{
		return map != null && table != null;
	}

	public WorldMap map()
	{
		return map;
	}

	public TransportTable table()
	{
		return table;
	}

	/** The stops of a network you may use, or none until the tables are loaded. */
	public List<Transport> stops(Transport.Kind kind)
	{
		TransportTable t = table;
		if (t == null)
		{
			return Collections.emptyList();
		}
		List<Transport> out = new ArrayList<>();
		for (Transport s : t.stops(kind))
		{
			if (usable.contains(s))
			{
				out.add(s);
			}
		}
		return out;
	}

	/** Whether you can use fairy rings (Fairytale II started with a staff, or the Lumbridge elite diary). Client thread. */
	public void setFairyRingsUsable(boolean usable)
	{
		if (usable != fairyRings)
		{
			fairyRings = usable;
			snapshotTick = -1;
		}
	}

	/** Adds transports found by using them; they need nothing and are usable at once. Client thread. */
	public void addTransports(List<Transport> found)
	{
		TransportTable t = table;
		if (t == null)
		{
			extra.addAll(found);
			return;
		}
		table = t.withAdded(found);
		Set<Transport> u = new HashSet<>(usable);
		u.addAll(found);
		usable = u;
		forget();
		policy.newInformation();
	}

	/** The spot to route to, or null for none, with the teleports that could start the trip. Client thread. */
	public void setTarget(WorldPoint wp, List<Planner.Landing> teleports)
	{
		WorldPoint old = target;
		List<Planner.Landing> l = teleports == null ? Collections.emptyList() : teleports;
		boolean sameSpot = wp == null ? old == null : wp.equals(old);
		boolean sameTeleports = l.size() == landings.size();
		for (int i = 0; sameTeleports && i < l.size(); i++)
		{
			sameTeleports = l.get(i).tile == landings.get(i).tile && l.get(i).ticks == landings.get(i).ticks;
		}
		if (sameSpot && sameTeleports)
		{
			return;
		}
		synchronized (publishing)
		{
			// a search still running is for the old pin: it may not publish
			generation.incrementAndGet();
			target = wp;
			landings = l;
			plan = null;
			route = null;
			from = 0;
			onRoute = false;
			showingWalk = false;
			policy.newTarget();
		}
		Future<?> running = pending;
		if (running != null && !running.isDone())
		{
			// and it need not run on, least of all when the pin is gone
			running.cancel(true);
		}
		if (wp != null)
		{
			request(ReplanPolicy.Why.TARGET);
		}
	}

	public void setTarget(WorldPoint wp)
	{
		setTarget(wp, Collections.emptyList());
	}

	/** A spot to cost from where you stand: a key to report it under, its tile, and the teleports that could start the trip. */
	public static final class Target
	{
		public final String key;
		public final int tile;
		public final List<Planner.Landing> landings;

		public Target(String key, int tile, List<Planner.Landing> landings)
		{
			this.key = key;
			this.tile = tile;
			this.landings = landings == null ? Collections.emptyList() : landings;
		}
	}

	private static final int ESTIMATE_EXPANSIONS = 300_000;
	private static final long ESTIMATE_BUDGET_NANOS = 800_000_000L;
	/** The whole batch of estimates shares this much of the executor; the pin's own route must not wait behind them. */
	private static final long ESTIMATE_BATCH_NANOS = 1_500_000_000L;

	/**
	 * Costs each target from where you stand on the background thread, teleports and rides weighed
	 * like a real plan, and hands back ticks per key, -1 where nothing reaches. Client thread.
	 */
	public void estimate(List<Target> targets, java.util.function.Consumer<Map<String, Integer>> done)
	{
		if (!client.isClientThread())
		{
			return;
		}
		Player me = client.getLocalPlayer();
		if (me == null || targets.isEmpty() || !ready() || client.getGameState() != GameState.LOGGED_IN || inInstance())
		{
			return;
		}
		if (snapshotTick < 0 || tick - snapshotTick >= SNAPSHOT_EVERY_TICKS)
		{
			refreshUsable();
		}
		final int start = Packed.of(me.getWorldLocation());
		final boolean avoid = config.avoidWilderness();
		long now = System.currentTimeMillis();
		long signature = estimateSignature(start, avoid, usable.size(), targets);
		if (signature == estimateSignature && now - estimateAtMs < ESTIMATE_FRESH_MS)
		{
			// the same spots from about the same place with the same teleports: the last answer still holds
			Map<String, Integer> known = estimateResult;
			if (known != null)
			{
				done.accept(known);
				return;
			}
			if (estimating != null && !estimating.isDone())
			{
				estimateDone = done;
				return;
			}
		}
		Future<?> batch = estimating;
		if (batch != null && !batch.isDone())
		{
			batch.cancel(true);
		}
		estimateSignature = signature;
		estimateAtMs = now;
		estimateResult = null;
		estimateDone = done;
		final Set<Transport> allowed = usable;
		final WorldMap m = map;
		final TransportTable tt = table;
		final List<Target> list = new ArrayList<>(targets);
		final int wanted = Math.min(ESTIMATE_EXPANSIONS, expansions(MAX_EXPANSIONS));
		estimating = submit(() ->
		{
			SearchBuffers buffers = SearchThread.buffers();
			// the batch's time runs from here: counted from the asking, a batch that waited behind a search had none left
			final long deadline = System.nanoTime() + ESTIMATE_BATCH_NANOS;
			boolean cut = false;
			Map<String, Integer> out = new HashMap<>();
			for (Target t : list)
			{
				if (Thread.currentThread().isInterrupted())
				{
					return;
				}
				if (System.nanoTime() >= deadline)
				{
					out.put(t.key, -1);
					cut = true;
					continue;
				}
				try
				{
					int budget = fit(wanted, buffers);
					if (budget == 0)
					{
						out.put(t.key, -1);
						cut = true;
						continue;
					}
					int goal = Router.walkableNear(m, t.tile);
					// a plan is many searches: the deadline holds for all of them together
					Planner.Plan made = Planner.plan(m, tt, allowed, start, goal, t.landings, Router.keepOut(avoid, start, goal), budget, ESTIMATE_BUDGET_NANOS, 0, buffers, deadline);
					if (System.nanoTime() >= deadline)
					{
						// cut short: what it has may not be its best way, so the spot counts as not costed
						out.put(t.key, -1);
						cut = true;
						continue;
					}
					out.put(t.key, made != null && made.reached() ? made.ticks : -1);
				}
				catch (RuntimeException e)
				{
					out.put(t.key, -1);
				}
				catch (OutOfMemoryError e)
				{
					buffers.release();
					outOfMemory();
					out.put(t.key, -1);
				}
			}
			if (!Thread.currentThread().isInterrupted())
			{
				if (cut)
				{
					// spots were left without a cost: the answer is asked again soon, not kept for minutes
					estimateAtMs = System.currentTimeMillis() - ESTIMATE_FRESH_MS + ESTIMATE_CUT_FRESH_MS;
				}
				estimateResult = out;
				java.util.function.Consumer<Map<String, Integer>> to = estimateDone;
				if (to != null)
				{
					to.accept(out);
				}
			}
		});
	}

	/**
	 * One number for a batch of estimates: where you stand to within 32 tiles, how many transports
	 * you may use (a level or a quest adds some), and every spot with the teleports that could
	 * start its trip.
	 */
	static long estimateSignature(int start, boolean avoidWilderness, int usableCount, List<Target> targets)
	{
		long h = Packed.plane(start);
		h = h * 31 + (Packed.x(start) >> 5);
		h = h * 31 + (Packed.y(start) >> 5);
		h = h * 31 + (avoidWilderness ? 1 : 0);
		h = h * 31 + usableCount;
		for (Target t : targets)
		{
			h = h * 31 + (t.key == null ? 0 : t.key.hashCode());
			h = h * 31 + t.tile;
			for (Planner.Landing l : t.landings)
			{
				h = h * 31 + l.tile;
				h = h * 31 + l.ticks;
			}
		}
		return h;
	}

	/** Tiles a search may look at now: fewer for a while after the client ran out of memory. */
	private int expansions(int wanted)
	{
		return System.currentTimeMillis() < lowMemoryUntilMs ? Math.min(wanted, LOW_MEMORY_EXPANSIONS) : wanted;
	}

	/**
	 * Tiles the search about to start may look at with the heap as it is: the number wanted when
	 * there is room, fewer when the heap is nearly full, 0 when the search should not run at all.
	 * Search thread, just before the search.
	 */
	private int fit(int wanted, SearchBuffers buffers)
	{
		Runtime rt = Runtime.getRuntime();
		long headroom = SearchBudget.headroom(rt.maxMemory(), rt.totalMemory(), rt.freeMemory());
		int fit = SearchBudget.fit(wanted, headroom, buffers.heldBytes());
		if (fit == 0)
		{
			// nothing will search with them for now, and the client needs the room more
			buffers.release();
		}
		if (fit < wanted && !headroomWarned)
		{
			headroomWarned = true;
			log.warn("Slayer Suite: the client has {} MB of memory free, so routes are searched over a smaller area, or not at all, until there is more", headroom >> 20);
		}
		return fit;
	}

	/** A search died for lack of heap: search a smaller area for a while, and rest altogether if even that fails. */
	private void outOfMemory()
	{
		long now = System.currentTimeMillis();
		if (now < lowMemoryUntilMs)
		{
			policy.pauseUntil(now + MEMORY_PAUSE_MS);
		}
		lowMemoryUntilMs = now + LOW_MEMORY_MS;
		if (!memoryWarned)
		{
			memoryWarned = true;
			log.warn("Slayer Suite: the client is short of memory, so routes are searched over a smaller area for a while");
		}
	}

	/** The current plan, or null while none is known. */
	public Planner.Plan plan()
	{
		return plan;
	}

	/** True while you stand on (or beside) the route; false before a teleport the plan asks for. */
	public boolean onRoute()
	{
		return onRoute;
	}

	/** True while the chevrons show the plain walk and the plan's teleport is only offered as quicker. */
	public boolean showingWalk()
	{
		return showingWalk;
	}

	public WorldPoint getTarget()
	{
		return target;
	}

	/** The current route, or null while none is known. */
	public Router.Route current()
	{
		return route;
	}

	/** Index of your tile on the route. */
	public int from()
	{
		return from;
	}

	/** Tiles still to walk; 0 when there is no route. */
	public int remainingTiles()
	{
		Router.Route r = route;
		return r == null ? 0 : Math.max(0, r.tiles.size() - 1 - from);
	}

	/** The transports still ahead, with their index on the route. */
	public List<Router.Step> remainingSteps()
	{
		Router.Route r = route;
		if (r == null)
		{
			return Collections.emptyList();
		}
		int f = from;
		List<Router.Step> out = new ArrayList<>();
		for (Router.Step s : r.steps)
		{
			if (s.index >= f)
			{
				out.add(s);
			}
		}
		return out;
	}

	/** The fairy ring code the route wants next: the first ring ride ahead, else a house ring landing's code; null when none. */
	public String nextFairyCode()
	{
		for (Router.Step s : remainingSteps())
		{
			if (s.transport.kind == Transport.Kind.FAIRY_RING && s.transport.display != null && s.transport.display.matches("[A-D][IJKL][PQRS]"))
			{
				return s.transport.display;
			}
		}
		Planner.Plan p = plan;
		if (p != null && p.teleport != null && p.teleport.label != null && !onRoute)
		{
			java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)fairy ring to ([A-D][IJKL][PQRS])\\b").matcher(p.teleport.label);
			if (m.find())
			{
				return m.group(1).toUpperCase(java.util.Locale.ROOT);
			}
		}
		return null;
	}

	/** True when the route gets all the way to the target. */
	public boolean reached()
	{
		Router.Route r = route;
		return r != null && r.reached;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.LOGIN_SCREEN || e.getGameState() == GameState.HOPPING)
		{
			// the pin stays; the way there is searched again once you are back in the world
			forget();
			lastTile = Integer.MIN_VALUE;
			// and what you may use is looked up again: another account may log in
			snapshotTick = -1;
			away = true;
		}
		else if (e.getGameState() == GameState.LOGGED_IN && away)
		{
			// back after a login or a hop. Every scene load passes through here too, and is neither.
			away = false;
			loginTick = tick;
		}
	}

	private boolean inInstance()
	{
		WorldView wv = client.getTopLevelWorldView();
		return wv != null && wv.isInstance();
	}

	@Subscribe
	public void onGameTick(GameTick t)
	{
		tick++;
		boolean settled = loginTick >= 0 && tick - loginTick >= 8;
		if (settled)
		{
			// quests and vars arrive a few ticks after login: what you may use is looked up again
			loginTick = -1;
			snapshotTick = -1;
		}
		if (target == null || client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		if (!ready())
		{
			if (tick % 5 == 0)
			{
				start();
			}
			return;
		}
		Player me = client.getLocalPlayer();
		if (me == null)
		{
			return;
		}
		boolean guide = guideSource.getAsBoolean();
		boolean woke = guide && !guiding;
		guiding = guide;
		if (policy.noWay() && snapshotTick >= 0 && tick - snapshotTick >= SNAPSHOT_EVERY_TICKS)
		{
			// a level, a quest or an unlocked shortcut may have opened the way since the search that failed
			refreshUsable();
		}
		if (settled)
		{
			// and the way is planned afresh with it
			request(ReplanPolicy.Why.TARGET);
			return;
		}
		if (inInstance())
		{
			// the map has no instances; the search over the loaded area stands in until you leave
			forget();
			return;
		}
		int here = Packed.of(me.getWorldLocation());
		boolean jumped = lastTile != Integer.MIN_VALUE && (Packed.plane(here) != Packed.plane(lastTile) || Packed.chebyshev(here, lastTile) > 25);
		lastTile = here;
		Planner.Plan p = plan;
		Router.Route r = route;
		if (jumped && (r == null || r.indexOf(here) < 0))
		{
			// you teleported, rode or climbed somewhere the route did not expect: plan again from here now
			request(ReplanPolicy.Why.JUMP);
			return;
		}
		if (p == null || r == null)
		{
			request(ReplanPolicy.Why.MISSING);
			return;
		}
		int idx = r.indexOf(here);
		if (idx >= 0)
		{
			if (standOn(r, idx))
			{
				policy.onRoute(idx);
			}
			return;
		}
		// beside the route is still on it (a ride lands you next to its stop); further away means a new plan
		int nearest = Integer.MAX_VALUE;
		int nearestAt = -1;
		int plane = Packed.plane(here);
		for (int i = 0; i < r.tiles.size(); i++)
		{
			int tile = r.tiles.get(i);
			if (Packed.plane(tile) != plane)
			{
				continue;
			}
			int d = Packed.chebyshev(tile, here);
			if (d < nearest || (d == nearest && i > from))
			{
				nearest = d;
				nearestAt = i;
			}
		}
		if (nearest <= OFF_ROUTE_TILES)
		{
			if (standOn(r, nearestAt))
			{
				policy.onRoute(nearestAt);
			}
			return;
		}
		synchronized (publishing)
		{
			if (route != r)
			{
				// a search has just published another route: it is read on the next tick
				return;
			}
			onRoute = false;
		}
		if (p.teleport != null && Packed.chebyshev(here, p.start) <= 25 && Packed.plane(here) == Packed.plane(p.start))
		{
			// still where the plan was made, waiting to teleport
			return;
		}
		// the plan left behind while nothing was drawn starts somewhere else: one fresh search as guiding returns
		request(woke ? ReplanPolicy.Why.WAKE : ReplanPolicy.Why.DRIFT);
	}

	/** Notes your place on the route the tick read, unless a search has published another since. Client thread. */
	private boolean standOn(Router.Route r, int index)
	{
		synchronized (publishing)
		{
			if (route != r)
			{
				return false;
			}
			from = index;
			onRoute = true;
			return true;
		}
	}

	/**
	 * Makes a finished search the plan, unless a newer search or another pin has taken its place.
	 * Everything a reader goes by is written together. Search thread.
	 */
	void publish(Planner.Plan made, int number, int start)
	{
		synchronized (publishing)
		{
			if (number != generation.get())
			{
				return;
			}
			policy.result(made.reached(), start, System.currentTimeMillis());
			// whenever a walk exists it is drawn, even when a teleport is quicker: the chevrons
			// are what people follow, and the card still names the teleport
			boolean walkShown = made.teleport != null && made.walk != null && made.walk.reached;
			from = 0;
			showingWalk = walkShown;
			onRoute = made.teleport == null || walkShown;
			route = walkShown ? made.walk : made.route;
			plan = made;
		}
	}

	/** Searches from where you stand to the target on the background thread, when the policy finds it worth it. Client thread. */
	private void request(ReplanPolicy.Why why)
	{
		WorldPoint to = target;
		Player me = client.getLocalPlayer();
		if (to == null || me == null || !ready())
		{
			return;
		}
		long now = System.currentTimeMillis();
		Future<?> running = pending;
		boolean searching = running != null && !running.isDone();
		int standing = Packed.of(me.getWorldLocation());
		if (!policy.take(why, now, guiding, searching, standing, Router.heuristic(standing, Packed.of(to))))
		{
			return;
		}
		if (searching)
		{
			// only a new pin or a teleport gets here while a search runs: its answer is already stale
			running.cancel(true);
		}
		if (snapshotTick < 0 || tick - snapshotTick >= SNAPSHOT_EVERY_TICKS)
		{
			refreshUsable();
		}
		if (inInstance())
		{
			return;
		}
		final int start = Packed.of(me.getWorldLocation());
		final int goal = Router.walkableNear(map, Packed.of(to));
		final Set<Transport> allowed = usable;
		final WorldMap m = map;
		final TransportTable tt = table;
		final boolean keepOut = Router.keepOut(config.avoidWilderness(), start, goal);
		final int walkUpTo = Math.max(100, config.floorPathMaxDistance());
		final List<Planner.Landing> l = landings;
		final int wanted = expansions(MAX_EXPANSIONS);
		final int number = generation.incrementAndGet();
		pending = submit(() ->
		{
			SearchBuffers buffers = SearchThread.buffers();
			try
			{
				int budget = fit(wanted, buffers);
				if (budget == 0)
				{
					// no room for a search: the plan stays as it is, and the policy asks again in its own time
					return;
				}
				Planner.Plan made = Planner.plan(m, tt, allowed, start, goal, l, keepOut, budget, SEARCH_BUDGET_NANOS, walkUpTo, buffers);
				if (Thread.currentThread().isInterrupted())
				{
					// cancelled part way: what it has is cut short, and says nothing about whether there is a way
					return;
				}
				publish(made, number, start);
			}
			catch (RuntimeException e)
			{
				log.debug("Slayer Suite: route search failed", e);
			}
			catch (OutOfMemoryError e)
			{
				// the search's own tables did not fit: they are let go, nothing else is harmed, and the next one is smaller
				buffers.release();
				outOfMemory();
			}
		});
	}

	/** Takes a fresh view of what you may use; when it differs in size, a search that found no way may be tried again. Client thread. */
	private void refreshUsable()
	{
		Set<Transport> fresh = computeUsable();
		if (fresh.size() != usable.size())
		{
			policy.newInformation();
		}
		usable = fresh;
		snapshotTick = tick;
	}

	/** The transports whose levels, quests and var conditions you meet. Client thread. */
	private Set<Transport> computeUsable()
	{
		TransportTable tt = table;
		if (tt == null)
		{
			return Collections.emptySet();
		}
		Map<Quest, Boolean> done = new HashMap<>();
		Set<Transport> out = new HashSet<>(tt.size());
		for (Transport t : tt.all())
		{
			if (t.needsItems || !skillsMet(t) || !questsMet(t, done) || !varsMet(t))
			{
				continue;
			}
			if (t.kind == Transport.Kind.FAIRY_RING && !fairyRings)
			{
				continue;
			}
			out.add(t);
		}
		return out;
	}

	private boolean skillsMet(Transport t)
	{
		for (Map.Entry<Skill, Integer> e : t.skills.entrySet())
		{
			if (client.getRealSkillLevel(e.getKey()) < e.getValue())
			{
				return false;
			}
		}
		return true;
	}

	private boolean questsMet(Transport t, Map<Quest, Boolean> done)
	{
		for (Quest q : t.quests)
		{
			Boolean finished = done.get(q);
			if (finished == null)
			{
				try
				{
					finished = q.getState(client) == QuestState.FINISHED;
				}
				catch (RuntimeException e)
				{
					finished = false;
				}
				done.put(q, finished);
			}
			if (!finished)
			{
				return false;
			}
		}
		return true;
	}

	private boolean varsMet(Transport t)
	{
		for (Transport.VarCheck c : t.varbits)
		{
			if (!c.holds(client.getVarbitValue(c.id)))
			{
				return false;
			}
		}
		for (Transport.VarCheck c : t.varplayers)
		{
			if (!c.holds(client.getVarpValue(c.id)))
			{
				return false;
			}
		}
		return true;
	}
}
