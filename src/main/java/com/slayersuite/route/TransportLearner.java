package com.slayersuite.route;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MenuAction;
import net.runelite.api.Player;
import net.runelite.api.WorldView;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.Text;

/**
 * Learns a transport the first time you use one the tables do not know: you click an object beside you and
 * a moment later you are somewhere you could not have walked to. The pair is kept in learned-ways.tsv under
 * the plugin's folder, in the tables' own layout, and routes use it from then on. A teleport is not a
 * transport: any other click between the object and the jump calls the watch off, and so does an object you
 * were not standing at.
 */
@Slf4j
@Singleton
public class TransportLearner
{
	private static final int WATCH_TICKS = 25;
	/** How far from the clicked object's tile you may stand when the jump comes. Big objects are named by one corner. */
	static final int BESIDE_TILES = 5;
	/** Object options that never carry you anywhere. */
	private static final Set<String> STAY_PUT = new HashSet<>(java.util.Arrays.asList(
		"bank", "collect", "deposit", "search", "pray", "pray-at", "examine", "read", "smelt", "cook", "chop down", "mine", "pick",
		"take", "fill", "craft-rune", "use-quickly", "steal-from", "check", "inspect", "fire", "repair", "pick-up", "set up"));
	private static final String HEADER = "# Origin\tDestination\tmenuOption menuTarget objectID\tSkills\tItems\tQuests\tVarbits\tVarPlayers\tDuration\tDisplay info";

	private final Client client;
	private final RouteService routes;
	private volatile Filepath file;
	private int tick;
	private int lastTile = Integer.MIN_VALUE;
	private int clickObject = -1;
	private String clickOption;
	private String clickTarget;
	private int clickTick = -1;
	/** The clicked object's tile, packed; the jump must start beside it. */
	private int clickTile = Integer.MIN_VALUE;
	private boolean loaded;
	private final Set<Integer> announced = new HashSet<>();

	@Inject
	public TransportLearner(Client client, RouteService routes)
	{
		this.client = client;
		this.routes = routes;
	}

	public void setFile(Filepath file)
	{
		this.file = file;
	}

	/** Reads what earlier sessions learned. */
	public void load()
	{
		Filepath f = file;
		if (loaded || f == null || !f.exists())
		{
			// once a session: the route service keeps what it was given when the plugin is turned off and on
			return;
		}
		loaded = true;
		try (InputStream in = f.openInputStream())
		{
			List<Transport> learned = TransportTable.parse(in, Transport.Kind.LEARNED);
			if (!learned.isEmpty())
			{
				routes.addTransports(learned);
				log.debug("Slayer Suite: {} learned transports", learned.size());
			}
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("Slayer Suite: learned transports could not be read", e);
		}
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked e)
	{
		// any click ends the watch on the last object: a spell, a tablet or a jewellery teleport after a
		// bank booth is not a way through the booth
		clickTick = -1;
		MenuAction a = e.getMenuAction();
		if (a != MenuAction.GAME_OBJECT_FIRST_OPTION && a != MenuAction.GAME_OBJECT_SECOND_OPTION && a != MenuAction.GAME_OBJECT_THIRD_OPTION
			&& a != MenuAction.GAME_OBJECT_FOURTH_OPTION && a != MenuAction.GAME_OBJECT_FIFTH_OPTION)
		{
			return;
		}
		String option = e.getMenuOption() == null ? "" : Text.removeTags(e.getMenuOption()).trim();
		if (!mayCarry(option))
		{
			return;
		}
		WorldView wv = client.getTopLevelWorldView();
		if (wv == null)
		{
			return;
		}
		net.runelite.api.coords.WorldPoint at = net.runelite.api.coords.WorldPoint.fromScene(wv, e.getParam0(), e.getParam1(), wv.getPlane());
		clickTile = Packed.of(at);
		clickObject = e.getId();
		clickOption = option;
		clickTarget = e.getMenuTarget() == null ? "" : Text.removeTags(e.getMenuTarget()).trim();
		clickTick = tick;
	}

	/** Whether an object's option can be a way somewhere. Banking, searching, skilling and the like never are. */
	static boolean mayCarry(String option)
	{
		if (option == null)
		{
			return false;
		}
		String o = option.trim().toLowerCase(java.util.Locale.ROOT);
		return !o.isEmpty() && !o.equals("walk here") && !o.equals("cancel") && !STAY_PUT.contains(o);
	}

	/** Whether a jump that began on this tile began at the clicked object: same floor, a few tiles at most. */
	static boolean beside(int from, int objectTile)
	{
		return objectTile != Integer.MIN_VALUE && Packed.plane(from) == Packed.plane(objectTile) && Packed.chebyshev(from, objectTile) <= BESIDE_TILES;
	}

	@Subscribe
	public void onGameTick(GameTick t)
	{
		tick++;
		Player me = client.getLocalPlayer();
		WorldView wv = client.getTopLevelWorldView();
		if (client.getGameState() != GameState.LOGGED_IN || me == null || wv == null || wv.isInstance())
		{
			lastTile = Integer.MIN_VALUE;
			return;
		}
		int here = Packed.of(me.getWorldLocation());
		if (clickTick >= 0 && tick - clickTick > WATCH_TICKS)
		{
			clickTick = -1;
		}
		if (lastTile != Integer.MIN_VALUE && clickTick >= 0 && here != lastTile)
		{
			boolean jump = Packed.plane(here) != Packed.plane(lastTile) || Packed.chebyshev(here, lastTile) > 2;
			if (jump)
			{
				if (beside(lastTile, clickTile))
				{
					learn(lastTile, here);
				}
				clickTick = -1;
			}
		}
		lastTile = here;
	}

	private void learn(int origin, int destination)
	{
		WorldMap map = routes.map();
		TransportTable table = routes.table();
		if (map == null || table == null || table.knows(origin, clickObject))
		{
			return;
		}
		// a jump you could have walked in a few steps is running or lag, not a transport
		Router.Route walk = Router.find(map, table, Collections.emptySet(), origin, destination, 3_000, System.nanoTime() + 50_000_000L, false, 8);
		if (walk.reached)
		{
			return;
		}
		int duration = Math.max(1, Math.min(10, tick - clickTick));
		Transport t = new Transport(origin, destination, clickOption, clickTarget, clickObject, duration, "", Collections.emptyMap(), Collections.emptySet(), Collections.emptyList(), Collections.emptyList(), false, Transport.Kind.LEARNED);
		List<Transport> one = new ArrayList<>(1);
		one.add(t);
		routes.addTransports(one);
		save(t);
		if (announced.add(clickObject))
		{
			client.addChatMessage(ChatMessageType.CONSOLE, "", "<col=00bfff>Slayer Suite:</col> learned the way through " + t.label() + " here; routes will use it.", null);
		}
	}

	private void save(Transport t)
	{
		Filepath f = file;
		if (f == null)
		{
			return;
		}
		try
		{
			Filepath dir = f.getParent();
			if (dir != null && !dir.exists())
			{
				dir.createDirectories();
			}
			String row = Packed.x(t.origin) + " " + Packed.y(t.origin) + " " + Packed.plane(t.origin) + "\t"
				+ Packed.x(t.destination) + " " + Packed.y(t.destination) + " " + Packed.plane(t.destination) + "\t"
				+ t.action + " " + t.name + " " + t.objectId + "\t\t\t\t\t\t" + t.duration + "\t\n";
			if (!f.exists())
			{
				f.write(HEADER + "\n" + row);
			}
			else
			{
				f.write(row, StandardOpenOption.APPEND);
			}
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("Slayer Suite: learned transport could not be saved", e);
		}
	}
}
