package com.slayersuite.route;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.api.Quest;
import net.runelite.api.Skill;

/**
 * The transports of the game, read from the Shortest Path project's tables (BSD 2-Clause, see
 * THIRD-PARTY-NOTICES.md) by column name: Origin, Destination, "menuOption menuTarget objectID",
 * Skills ("70 Agility"), Items, Quests, Varbits and VarPlayers ("id=value;id>value"), Duration.
 *
 * Requirements fail closed. A row is kept but left out of routes when it asks for something
 * carried, coins aside, and when the reader cannot check all of it: a value in a column it does
 * not know, a skill or quest the client does not name, a condition it cannot read. A longer route
 * is better than one through a transport you cannot use.
 */
public final class TransportTable
{
	private static final String DIR = "/com/slayersuite/route/transports/";
	private static final String PATCHES = "/com/slayersuite/route/spirit-tree-patches.tsv";
	private static final String OPTION = "menuOption menuTarget objectID";
	/** The columns the reader knows. A value in any other column closes its row. */
	private static final Set<String> COLUMNS = new HashSet<>(Arrays.asList(
		"Origin", "Destination", OPTION, "Skills", "Items", "Quests", "Varbits", "VarPlayers", "Duration", "Display info"));
	private static final Pattern VAR = Pattern.compile("(\\d+)([=<>&])(-?\\d+)");
	private static final Map<String, Quest> QUESTS = new HashMap<>();
	private static final int NO_TILE = Integer.MIN_VALUE;

	static
	{
		for (Quest q : Quest.values())
		{
			QUESTS.put(q.getName(), q);
		}
	}

	private final Map<Integer, List<Transport>> byOrigin;
	private final List<Transport> all;
	private final Map<Transport.Kind, List<Transport>> stops;
	private final Set<Integer> stopTiles;

	private TransportTable(List<Transport> all)
	{
		this.all = Collections.unmodifiableList(all);
		Map<Integer, List<Transport>> map = new HashMap<>();
		Map<Transport.Kind, List<Transport>> byKind = new java.util.EnumMap<>(Transport.Kind.class);
		Set<Integer> tiles = new java.util.HashSet<>();
		for (Transport t : all)
		{
			if (t.kind.network())
			{
				// a stop of a network: rides between stops are planned, not searched tile by tile
				byKind.computeIfAbsent(t.kind, k -> new ArrayList<>()).add(t);
				tiles.add(t.origin);
				continue;
			}
			map.computeIfAbsent(t.origin, k -> new ArrayList<>(2)).add(t);
		}
		this.byOrigin = map;
		this.stops = byKind;
		this.stopTiles = tiles;
	}

	/** Reads every bundled table: objects, shortcuts, and the rides between the stops of each network. */
	public static TransportTable load()
	{
		return load(null);
	}

	/** As above; every row the reader could not check is described in {@code doubts}, when given. */
	static TransportTable load(List<String> doubts)
	{
		List<Transport> all = new ArrayList<>(80000);
		all.addAll(table("transports.tsv", Transport.Kind.OBJECT, doubts));
		all.addAll(table("extra-transports.tsv", Transport.Kind.OBJECT, doubts));
		all.addAll(table("agility_shortcuts.tsv", Transport.Kind.SHORTCUT, doubts));
		all.addAll(table("boats.tsv", Transport.Kind.BOAT, doubts));
		all.addAll(table("ships.tsv", Transport.Kind.SHIP, doubts));
		all.addAll(table("charter_ships.tsv", Transport.Kind.CHARTER, doubts));
		all.addAll(table("teleportation_portals.tsv", Transport.Kind.PORTAL, doubts));
		all.addAll(table("teleportation_levers.tsv", Transport.Kind.LEVER, doubts));
		all.addAll(withoutOwned(table("spirit_trees.tsv", Transport.Kind.SPIRIT_TREE, doubts)));
		all.addAll(withFairyCodes(withoutOwned(table("fairy_rings.tsv", Transport.Kind.FAIRY_RING, doubts))));
		all.addAll(table("gnome_gliders.tsv", Transport.Kind.GLIDER, doubts));
		all.addAll(table("magic_mushtrees.tsv", Transport.Kind.MUSHTREE, doubts));
		all.addAll(table("quetzals.tsv", Transport.Kind.QUETZAL, doubts));
		return new TransportTable(all);
	}

	private static List<Transport> table(String name, Transport.Kind kind, List<String> doubts)
	{
		List<String> found = doubts == null ? null : new ArrayList<>();
		List<Transport> rows = parse(resource(DIR + name), kind, found);
		if (found != null)
		{
			for (String doubt : found)
			{
				doubts.add(name + " " + doubt);
			}
		}
		return rows;
	}

	/** A stop of a network sits here (a ring, a tree, a glider pad), possibly on a solid tile. */
	public boolean isStop(int packed)
	{
		return stopTiles.contains(packed);
	}

	private static final String FAIRY_CODES = "/com/slayersuite/data/fairy-codes.tsv";

	/**
	 * Fairy ring stops get their code (CKS, BKP...) as display, from the wiki's code table matched
	 * by tile; a ride then reads "Fairy ring to CKS". A ring the wiki's table does not list keeps the
	 * code its landing row gives.
	 */
	static List<Transport> withFairyCodes(List<Transport> rings)
	{
		Map<Integer, String> codes = fairyCodes();
		List<Transport> out = new ArrayList<>(rings.size());
		for (Transport t : rings)
		{
			String code = null;
			for (Map.Entry<Integer, String> e : codes.entrySet())
			{
				int tile = e.getKey();
				if (Packed.plane(tile) == Packed.plane(t.origin) && Packed.chebyshev(tile, t.origin) <= 3)
				{
					code = e.getValue();
					break;
				}
			}
			if (code == null && t.display.matches("[A-D] [IJKL] [PQRS]"))
			{
				code = t.display.replace(" ", "");
			}
			out.add(code == null ? t : new Transport(t.origin, t.destination, t.action, t.name, t.objectId, t.duration, code,
				t.skills, t.quests, t.varbits, t.varplayers, t.needsItems, t.kind));
		}
		return out;
	}

	/**
	 * Leaves out of routes the stops a player may not have: a spirit tree grown in a farming patch,
	 * and the tree or ring of a player-owned house. The tables do not say whether they exist, and
	 * the plugin cannot see it.
	 */
	static List<Transport> withoutOwned(List<Transport> stops)
	{
		List<int[]> patches = patches();
		List<Transport> out = new ArrayList<>(stops.size());
		for (Transport t : stops)
		{
			int x = Packed.x(t.origin);
			int y = Packed.y(t.origin);
			boolean owned = inHouse(x, y);
			for (int[] p : patches)
			{
				owned |= x >= p[0] && y >= p[1] && x <= p[2] && y <= p[3];
			}
			out.add(owned ? t.closed() : t);
		}
		return out;
	}

	/** The player-owned house, which the game keeps apart from the world; the bounds are upstream's. */
	private static boolean inHouse(int x, int y)
	{
		return x >= 1856 && x <= 2111 && y >= 7040 && y <= 7111;
	}

	/** The farming patches a spirit tree can grow in, each as x1, y1, x2, y2, from upstream's list. */
	private static List<int[]> patches()
	{
		List<int[]> out = new ArrayList<>();
		try (BufferedReader in = new BufferedReader(new InputStreamReader(resource(PATCHES), StandardCharsets.UTF_8)))
		{
			String header = in.readLine();
			List<String> names = Arrays.asList((header == null ? "" : header.replaceFirst("^#\\s*", "")).split("\t"));
			int[] at = {names.indexOf("x1"), names.indexOf("y1"), names.indexOf("x2"), names.indexOf("y2")};
			String line;
			while ((line = in.readLine()) != null)
			{
				if (line.startsWith("#") || line.trim().isEmpty())
				{
					continue;
				}
				String[] f = line.split("\t", -1);
				int[] box = new int[4];
				for (int i = 0; i < 4; i++)
				{
					box[i] = Integer.parseInt(f[at[i]].trim());
				}
				out.add(box);
			}
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
		catch (RuntimeException e)
		{
			throw new IllegalStateException("spirit tree patches could not be read", e);
		}
		if (out.isEmpty())
		{
			// without the patches nobody can say which trees are planted: better no routes than wrong ones
			throw new IllegalStateException("no spirit tree patches in " + PATCHES);
		}
		return out;
	}

	private static volatile Map<String, String> fairyPlaces;

	/** Where a fairy ring code lands, in the wiki's words ("Morytania: Canifis"), or "" when unknown. */
	public static String fairyPlace(String code)
	{
		Map<String, String> places = fairyPlaces;
		if (places == null)
		{
			places = new HashMap<>();
			try (InputStream in = TransportTable.class.getResourceAsStream(FAIRY_CODES))
			{
				if (in != null)
				{
					java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
					String line;
					while ((line = r.readLine()) != null)
					{
						String[] f = line.split("\t");
						if (!line.startsWith("#") && f.length >= 4)
						{
							places.put(f[0].trim(), f[3].trim());
						}
					}
				}
			}
			catch (IOException | RuntimeException e)
			{
				// no places
			}
			fairyPlaces = places;
		}
		String p = code == null ? null : places.get(code.toUpperCase(java.util.Locale.ROOT));
		return p == null ? "" : p;
	}

	/** Ring tile (plane 0) -> code, from fairy-codes.tsv; empty when the file is missing. */
	static Map<Integer, String> fairyCodes()
	{
		Map<Integer, String> out = new HashMap<>();
		try (InputStream in = TransportTable.class.getResourceAsStream(FAIRY_CODES))
		{
			if (in == null)
			{
				return out;
			}
			java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
			String line;
			while ((line = r.readLine()) != null)
			{
				if (line.isEmpty() || line.startsWith("#"))
				{
					continue;
				}
				String[] f = line.split("\t");
				if (f.length >= 3)
				{
					out.put(Packed.of(Integer.parseInt(f[1].trim()), Integer.parseInt(f[2].trim()), 0), f[0].trim());
				}
			}
		}
		catch (IOException | RuntimeException e)
		{
			// no codes: rings stay unnamed
		}
		return out;
	}

	private static InputStream resource(String path)
	{
		InputStream in = TransportTable.class.getResourceAsStream(path);
		if (in == null)
		{
			throw new IllegalStateException("missing " + path);
		}
		return in;
	}

	/** A table with these transports added; the old one is untouched, so a running search keeps its view. */
	public TransportTable withAdded(List<Transport> extra)
	{
		List<Transport> merged = new ArrayList<>(all.size() + extra.size());
		merged.addAll(all);
		merged.addAll(extra);
		return new TransportTable(merged);
	}

	/** The stops of a network, each with its own requirements and name. */
	public List<Transport> stops(Transport.Kind kind)
	{
		List<Transport> list = stops.get(kind);
		return list == null ? Collections.emptyList() : list;
	}

	/** Every network kind that has stops. */
	public Set<Transport.Kind> networks()
	{
		return stops.keySet();
	}

	/** True when a transport through this object already leaves the tile. */
	public boolean knows(int origin, int objectId)
	{
		for (Transport t : from(origin))
		{
			if (t.objectId == objectId)
			{
				return true;
			}
		}
		return false;
	}

	public List<Transport> from(int packed)
	{
		List<Transport> list = byOrigin.get(packed);
		return list == null ? Collections.emptyList() : list;
	}

	public List<Transport> all()
	{
		return all;
	}

	public int size()
	{
		return all.size();
	}

	static List<Transport> parse(InputStream source, Transport.Kind kind)
	{
		return parse(source, kind, null);
	}

	/**
	 * One table. In a network's table a row with only an origin is a stop, and a row with only a
	 * destination says what landing there takes; it is folded into the stops beside it. Every row
	 * the reader could not check is described in {@code doubts}, when given.
	 */
	static List<Transport> parse(InputStream source, Transport.Kind kind, List<String> doubts)
	{
		boolean network = kind.network();
		List<Transport> out = new ArrayList<>();
		List<Transport> landings = new ArrayList<>();
		try (BufferedReader in = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8)))
		{
			String header = in.readLine();
			if (header == null)
			{
				return out;
			}
			String[] names = header.replaceFirst("^#\\s*", "").split("\t");
			Map<String, Integer> col = new HashMap<>();
			List<Integer> unknown = new ArrayList<>();
			for (int i = 0; i < names.length; i++)
			{
				names[i] = names[i].trim();
				if (!COLUMNS.contains(names[i]) || col.putIfAbsent(names[i], i) != null)
				{
					unknown.add(i);
				}
			}
			for (String key : new String[]{"Origin", "Destination", OPTION})
			{
				if (!col.containsKey(key))
				{
					throw new IllegalStateException("transport table without a " + key + " column");
				}
			}
			String line;
			String heading = "";
			int number = 1;
			while ((line = in.readLine()) != null)
			{
				number++;
				if (line.startsWith("#"))
				{
					// the first cell names what follows; upstream keeps notes in the cells after it
					heading = line.substring(1).split("\t", 2)[0].trim();
					continue;
				}
				if (line.isEmpty())
				{
					continue;
				}
				String[] f = line.split("\t", -1);
				String from = cell(f, col, "Origin").trim();
				String to = cell(f, col, "Destination").trim();
				int origin = point(from);
				int destination = point(to);
				if ((origin == NO_TILE && !from.isEmpty()) || (destination == NO_TILE && !to.isEmpty()))
				{
					note(doubts, number, "a tile that is not x y plane, row not loaded");
					continue;
				}
				if (origin == NO_TILE && destination == NO_TILE)
				{
					continue;
				}
				boolean landing = network && origin == NO_TILE;
				if (landing)
				{
					origin = destination;
				}
				else if (network && destination == NO_TILE)
				{
					// a stop: its destination is filled in when the rides are made
					destination = origin;
				}
				else if (network)
				{
					// a ride of its own inside a network's table: the planner has no place for one
					note(doubts, number, "a stop with its own destination, row not loaded");
					continue;
				}
				else if (origin == NO_TILE || destination == NO_TILE)
				{
					continue;
				}
				String option = cell(f, col, OPTION).trim();
				String[] tok = option.isEmpty() ? new String[0] : option.split(" +");
				int objectId = -1;
				int nameEnd = tok.length;
				if (tok.length > 1 && tok[tok.length - 1].matches("\\d+"))
				{
					objectId = Integer.parseInt(tok[tok.length - 1]);
					nameEnd--;
				}
				String action = tok.length == 0 ? "Use" : tok[0];
				String name = nameEnd > 1 ? String.join(" ", java.util.Arrays.copyOfRange(tok, 1, nameEnd)) : "";
				int duration = kind.defaultDuration();
				try
				{
					String d = cell(f, col, "Duration").trim();
					duration = d.isEmpty() ? kind.defaultDuration() : Math.max(1, Integer.parseInt(d));
				}
				catch (NumberFormatException ignored)
				{
					// a blank or odd duration counts as the kind's usual one
				}
				String display = cell(f, col, "Display info").trim();
				if (display.isEmpty() && network && !landing && kind != Transport.Kind.FAIRY_RING)
				{
					// a ring is named by its code, which its landing row gives; the ring table's headings are notes
					display = heading;
				}
				Map<Skill, Integer> skills = skills(cell(f, col, "Skills"));
				Set<Quest> quests = quests(cell(f, col, "Quests"));
				List<Transport.VarCheck> varbits = vars(cell(f, col, "Varbits"));
				List<Transport.VarCheck> varplayers = vars(cell(f, col, "VarPlayers"));
				String doubt = skills == null ? "Skills" : quests == null ? "Quests" : varbits == null ? "Varbits"
					: varplayers == null ? "VarPlayers" : strange(f, names, unknown);
				if (doubt != null)
				{
					note(doubts, number, doubt + " not understood, row left out of routes");
				}
				Transport t = new Transport(origin, destination, action, name, objectId, duration, display,
					skills == null ? Collections.emptyMap() : skills, quests == null ? Collections.emptySet() : quests,
					varbits == null ? Collections.emptyList() : varbits, varplayers == null ? Collections.emptyList() : varplayers,
					doubt != null || needsItems(cell(f, col, "Items")), kind);
				(landing ? landings : out).add(t);
			}
		}
		catch (IOException e)
		{
			throw new UncheckedIOException(e);
		}
		return network ? withLandings(out, landings, kind, doubts) : out;
	}

	/**
	 * Every stop with what landing on it takes. Upstream rides from each boarding row to each
	 * landing row further than a few tiles away, so the landing rows within that radius are the
	 * stop's own. A stop nothing lands on could only be boarded; the planner cannot tell boarding
	 * from arriving, so it is left out of routes.
	 */
	private static List<Transport> withLandings(List<Transport> stops, List<Transport> landings, Transport.Kind kind, List<String> doubts)
	{
		List<Transport> out = new ArrayList<>(stops.size());
		for (Transport stop : stops)
		{
			Transport whole = null;
			for (Transport row : landings)
			{
				if (Packed.chebyshev(stop.origin, row.origin) <= kind.sameStop())
				{
					whole = (whole == null ? stop : whole).landing(row);
				}
			}
			if (whole == null)
			{
				if (doubts != null)
				{
					doubts.add("stop at " + Packed.x(stop.origin) + " " + Packed.y(stop.origin) + " " + Packed.plane(stop.origin) + ": no landing row beside it, left out of routes");
				}
				whole = stop.closed();
			}
			out.add(whole);
		}
		return out;
	}

	private static void note(List<String> doubts, int number, String what)
	{
		if (doubts != null)
		{
			doubts.add("line " + number + ": " + what);
		}
	}

	private static String cell(String[] f, Map<String, Integer> col, String name)
	{
		Integer i = col.get(name);
		return i == null || i >= f.length ? "" : f[i];
	}

	/** The name of a column the reader does not know in which the row holds a value, or null. */
	private static String strange(String[] f, String[] names, List<Integer> unknown)
	{
		for (int i : unknown)
		{
			if (i < f.length && !f[i].trim().isEmpty())
			{
				return "column '" + names[i] + "'";
			}
		}
		for (int i = names.length; i < f.length; i++)
		{
			if (!f[i].trim().isEmpty())
			{
				return "a cell past the last column";
			}
		}
		return null;
	}

	/** "x y plane" to a packed tile; NO_TILE when blank or malformed. */
	private static int point(String s)
	{
		String[] p = s.trim().split(" +");
		if (p.length != 3)
		{
			return NO_TILE;
		}
		try
		{
			return Packed.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
		}
		catch (NumberFormatException e)
		{
			return NO_TILE;
		}
	}

	/**
	 * "70 Agility;50 Strength" to levels by skill. Null when a part is anything else: a total
	 * level, a combat level, quest points or music tracks, which the route service does not read,
	 * or a skill the client does not name.
	 */
	private static Map<Skill, Integer> skills(String s)
	{
		if (s == null || s.trim().isEmpty())
		{
			return Collections.emptyMap();
		}
		Map<Skill, Integer> out = new EnumMap<>(Skill.class);
		for (String part : s.split(";"))
		{
			if (part.trim().isEmpty())
			{
				continue;
			}
			String[] p = part.trim().split(" +");
			if (p.length != 2)
			{
				return null;
			}
			Skill skill = null;
			for (Skill sk : Skill.values())
			{
				if (sk.getName().equalsIgnoreCase(p[1]))
				{
					skill = sk;
				}
			}
			int level;
			try
			{
				level = "Max".equals(p[0]) ? 99 : Integer.parseInt(p[0]);
			}
			catch (NumberFormatException e)
			{
				return null;
			}
			if (skill == null || level < 0)
			{
				return null;
			}
			out.merge(skill, level, Math::max);
		}
		return out.isEmpty() ? Collections.emptyMap() : out;
	}

	/** "Dragon Slayer I;Recipe for Disaster" to quests. Null when a name is not a quest the client knows. */
	private static Set<Quest> quests(String s)
	{
		if (s == null || s.trim().isEmpty())
		{
			return Collections.emptySet();
		}
		Set<Quest> out = EnumSet.noneOf(Quest.class);
		for (String part : s.split(";"))
		{
			String want = part.trim();
			if (want.isEmpty())
			{
				continue;
			}
			Quest quest = QUESTS.get(want);
			if (quest == null)
			{
				return null;
			}
			out.add(quest);
		}
		return out.isEmpty() ? Collections.emptySet() : out;
	}

	/**
	 * "4070=0;10032>0;4560&2" to conditions. Null when a part is anything but a number, one of
	 * = > < &, and a number: upstream's @ (minutes since a cooldown began) is not checked here.
	 */
	private static List<Transport.VarCheck> vars(String s)
	{
		if (s == null || s.trim().isEmpty())
		{
			return Collections.emptyList();
		}
		List<Transport.VarCheck> out = new ArrayList<>(2);
		for (String part : s.split(";"))
		{
			String r = part.trim();
			if (r.isEmpty())
			{
				continue;
			}
			Matcher m = VAR.matcher(r);
			if (!m.matches())
			{
				return null;
			}
			try
			{
				out.add(new Transport.VarCheck(Integer.parseInt(m.group(1)), m.group(2).charAt(0), Integer.parseInt(m.group(3))));
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}
		return out.isEmpty() ? Collections.emptyList() : out;
	}

	/**
	 * True when the row asks for something carried. The plugin does not see what you carry, so
	 * every such row is left out of routes, with one exception: coins are assumed carried. A
	 * quantity of zero means the item must not be carried (no cape into Castle Wars), and an
	 * UNLOCK_ name is account state the tables keep with the items; neither can be checked.
	 */
	private static boolean needsItems(String items)
	{
		if (items.trim().isEmpty())
		{
			return false;
		}
		boolean asked = false;
		for (String and : items.replace(" ", "").toUpperCase(Locale.ROOT).split("&"))
		{
			if (and.isEmpty())
			{
				// upstream also writes && for &
				continue;
			}
			asked = true;
			boolean coins = false;
			for (String or : and.split("\\|"))
			{
				String[] p = or.split("=", -1);
				coins |= p.length == 2 && "COINS".equals(p[0]) && positive(p[1]);
			}
			if (!coins)
			{
				return true;
			}
		}
		return !asked;
	}

	private static boolean positive(String number)
	{
		try
		{
			return Integer.parseInt(number) > 0;
		}
		catch (NumberFormatException e)
		{
			return false;
		}
	}
}
