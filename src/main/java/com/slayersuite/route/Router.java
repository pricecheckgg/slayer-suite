package com.slayersuite.route;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Finds a way from one tile to another over the world map, stepping tile to tile and using any
 * transport you are allowed. A* with the straight-line tile distance as its guide. When the
 * target cannot be reached within the budget, the route runs to the tile that got nearest.
 */
public final class Router
{
	/** A transport used on the route, at the given index of its tiles. */
	public static final class Step
	{
		public final int index;
		public final Transport transport;

		Step(int index, Transport transport)
		{
			this.index = index;
			this.transport = transport;
		}
	}

	public static final class Route
	{
		/** Packed tiles from the start to the end, inclusive. */
		public final List<Integer> tiles;
		public final List<Step> steps;
		public final boolean reached;
		public final int cost;
		private final IntIntMap index;

		Route(List<Integer> tiles, List<Step> steps, boolean reached, int cost)
		{
			this.tiles = Collections.unmodifiableList(tiles);
			this.steps = Collections.unmodifiableList(steps);
			this.reached = reached;
			this.cost = cost;
			index = new IntIntMap(tiles.size());
			for (int i = 0; i < tiles.size(); i++)
			{
				index.put(tiles.get(i), i);
			}
		}

		/** Where a tile sits on the route, or -1. */
		public int indexOf(int packed)
		{
			return index.get(packed, -1);
		}

		public int end()
		{
			return tiles.get(tiles.size() - 1);
		}
	}

	private Router()
	{
	}

	/**
	 * @param usable the transports whose requirements you meet; others are ignored
	 * @param maxExpansions tiles to look at before giving up on reaching the target
	 * @param deadlineNanos System.nanoTime() after which the search stops and returns its best
	 */
	public static Route find(WorldMap map, TransportTable transports, Set<Transport> usable, int start, int target, int maxExpansions, long deadlineNanos)
	{
		return find(map, transports, usable, start, target, maxExpansions, deadlineNanos, false);
	}

	/** As above; with avoidWilderness the route never sets foot in the Wilderness, on the surface or below it. */
	public static Route find(WorldMap map, TransportTable transports, Set<Transport> usable, int start, int target, int maxExpansions, long deadlineNanos, boolean avoidWilderness)
	{
		return find(map, transports, usable, start, target, maxExpansions, deadlineNanos, avoidWilderness, Integer.MAX_VALUE);
	}

	/** As above; a route costing more than maxCost is not worth finding, so the search stops growing past it. */
	public static Route find(WorldMap map, TransportTable transports, Set<Transport> usable, int start, int target, int maxExpansions, long deadlineNanos, boolean avoidWilderness, int maxCost)
	{
		return find(map, transports, usable, start, target, maxExpansions, deadlineNanos, avoidWilderness, maxCost, new SearchBuffers());
	}

	/**
	 * As above, writing into buffers the calling thread owns instead of making its own. They are
	 * wiped first, so what an earlier search left in them (finished, stopped or cut short) does not
	 * matter, and the route that comes back holds nothing of them.
	 */
	static Route find(WorldMap map, TransportTable transports, Set<Transport> usable, int start, int target, int maxExpansions, long deadlineNanos, boolean avoidWilderness, int maxCost, SearchBuffers buffers)
	{
		buffers.begin(map, transports);
		IntHeap open = buffers.open();
		int[] around = buffers.around();
		buffers.improve(start, 0, SearchBuffers.START);
		open.push(heuristic(start, target), start);
		int best = start;
		int bestH = heuristic(start, target);
		boolean reached = false;
		int expanded = 0;
		while (!open.isEmpty())
		{
			int f = open.peekKey();
			int node = open.pop();
			int gn = buffers.cost(node);
			int h = heuristic(node, target);
			if (f > gn + h)
			{
				continue;
			}
			if (node == target)
			{
				reached = true;
				best = node;
				break;
			}
			if (++expanded > maxExpansions || (expanded & 1023) == 0 && (System.nanoTime() > deadlineNanos || Thread.currentThread().isInterrupted()))
			{
				break;
			}
			if (gn >= maxCost)
			{
				continue;
			}
			if (h < bestH)
			{
				bestH = h;
				best = node;
			}
			int nx = Packed.x(node);
			int ny = Packed.y(node);
			int nz = Packed.plane(node);
			int ng = gn + 1;
			int count = neighbours(map, nx, ny, nz, around);
			for (int i = 0; i < count; i++)
			{
				int nb = around[i];
				if (avoidWilderness && inWilderness(nb))
				{
					continue;
				}
				if (buffers.improve(nb, ng, step(node, nb)))
				{
					open.push(ng + heuristic(nb, target), nb);
				}
			}
			int mark = buffers.mark(node);
			if ((mark & SearchBuffers.BESIDE_SOLID) != 0)
			{
				// a stop that is solid in the map (a fairy ring, a tree) is stepped onto from beside it
				for (int dx = -1; dx <= 1; dx++)
				{
					for (int dy = -1; dy <= 1; dy++)
					{
						if (dx == 0 && dy == 0)
						{
							continue;
						}
						int adj = Packed.of(nx + dx, ny + dy, nz);
						if (!map.isBlocked(adj) || (!transports.isStop(adj) && transports.from(adj).isEmpty()) || (avoidWilderness && inWilderness(adj)))
						{
							continue;
						}
						if (buffers.improve(adj, ng, step(node, adj)))
						{
							open.push(ng + heuristic(adj, target), adj);
						}
					}
				}
			}
			if ((mark & SearchBuffers.LEAVES) != 0)
			{
				for (Transport t : transports.from(node))
				{
					if (!usable.contains(t) || (avoidWilderness && inWilderness(t.destination)))
					{
						continue;
					}
					int rg = gn + t.duration;
					if (buffers.improve(t.destination, rg, SearchBuffers.RIDE))
					{
						buffers.rode(t.destination, t, node);
						open.push(rg + heuristic(t.destination, target), t.destination);
					}
				}
			}
		}
		buffers.expanded = expanded;
		// the way back from the end, copied out: the route keeps nothing of the buffers
		List<Integer> tiles = new ArrayList<>();
		int at = best;
		while (true)
		{
			tiles.add(at);
			byte way = buffers.way(at);
			if (at == start || way == SearchBuffers.START)
			{
				break;
			}
			at = way == SearchBuffers.RIDE ? buffers.rideFrom(at) : stepBack(at, way);
		}
		Collections.reverse(tiles);
		List<Step> steps = new ArrayList<>();
		for (int i = 1; i < tiles.size(); i++)
		{
			int tile = tiles.get(i);
			Transport t = buffers.way(tile) == SearchBuffers.RIDE ? buffers.rideTo(tile) : null;
			if (t != null && t.origin == tiles.get(i - 1))
			{
				steps.add(new Step(i - 1, t));
			}
		}
		int cost = buffers.cost(best);
		return new Route(tiles, steps, reached, cost == SearchBuffers.UNSEEN ? 0 : cost);
	}

	/**
	 * The tiles one step away that can be walked to, written into out; returns how many. The same
	 * tiles in the same order as WorldMap.neighbours, which it has to keep matching, without a new
	 * array for every tile a search looks at.
	 */
	static int neighbours(WorldMap map, int x, int y, int z, int[] out)
	{
		boolean n = map.n(x, y, z);
		boolean e = map.e(x, y, z);
		boolean s = map.s(x, y, z);
		boolean w = map.w(x, y, z);
		if (!n && !e && !s && !w)
		{
			// standing inside something solid: rare, and the map's own rule for getting out applies
			int[] around = map.neighbours(Packed.of(x, y, z));
			System.arraycopy(around, 0, out, 0, around.length);
			return around.length;
		}
		int k = 0;
		if (n)
		{
			out[k++] = Packed.of(x, y + 1, z);
		}
		if (n && e && map.e(x, y + 1, z) && map.n(x + 1, y, z))
		{
			out[k++] = Packed.of(x + 1, y + 1, z);
		}
		if (e)
		{
			out[k++] = Packed.of(x + 1, y, z);
		}
		if (s && e && map.e(x, y - 1, z) && map.s(x + 1, y, z))
		{
			out[k++] = Packed.of(x + 1, y - 1, z);
		}
		if (s)
		{
			out[k++] = Packed.of(x, y - 1, z);
		}
		if (s && w && map.w(x, y - 1, z) && map.s(x - 1, y, z))
		{
			out[k++] = Packed.of(x - 1, y - 1, z);
		}
		if (w)
		{
			out[k++] = Packed.of(x - 1, y, z);
		}
		if (n && w && map.w(x, y + 1, z) && map.n(x - 1, y, z))
		{
			out[k++] = Packed.of(x - 1, y + 1, z);
		}
		return k;
	}

	/**
	 * A step from a tile to one beside it on the same floor, as a number from 1 to 9. A search
	 * keeps this for each tile in place of the tile it came from: a byte where that takes an int.
	 */
	static byte step(int from, int to)
	{
		int dx = (Packed.x(to) - Packed.x(from) + 1) & 0x7FFF;
		int dy = (Packed.y(to) - Packed.y(from) + 1) & 0x7FFF;
		return (byte) (1 + dx * 3 + dy);
	}

	/** The tile a step came from. */
	static int stepBack(int to, int step)
	{
		int dx = (step - 1) / 3 - 1;
		int dy = (step - 1) % 3 - 1;
		return Packed.of(Packed.x(to) - dx, Packed.y(to) - dy, Packed.plane(to));
	}

	/** One route: the head, then a ride at its last tile, then the tail. */
	static Route join(Route head, Transport ride, Route tail)
	{
		List<Integer> tiles = new ArrayList<>(head.tiles.size() + tail.tiles.size());
		tiles.addAll(head.tiles);
		tiles.addAll(tail.tiles);
		List<Step> steps = new ArrayList<>(head.steps);
		steps.add(new Step(head.tiles.size() - 1, ride));
		for (Step s : tail.steps)
		{
			steps.add(new Step(s.index + head.tiles.size(), s.transport));
		}
		return new Route(tiles, steps, head.reached && tail.reached, head.cost + ride.duration + tail.cost);
	}

	/**
	 * Tiles between the two points as the crow flies, with dungeons folded onto the ground above
	 * them (they are stored 6400 tiles north), so a search for a spot underground heads for the
	 * ground over it, where its entrance usually is. Floors are ignored; a staircase bridges them.
	 */
	static int heuristic(int a, int b)
	{
		int ay = Packed.y(a);
		int by = Packed.y(b);
		if (ay >= 6400)
		{
			ay -= 6400;
		}
		if (by >= 6400)
		{
			by -= 6400;
		}
		return Math.max(Math.abs(Packed.x(a) - Packed.x(b)), Math.abs(ay - by));
	}

	/**
	 * The tile itself when it can be stood on, else the same spot on another floor that can: the
	 * data's spawn pins carry no floor, and some basements sit on floor 3 in the map.
	 */
	public static int walkableNear(WorldMap map, int packed)
	{
		if (!map.isBlocked(packed))
		{
			return packed;
		}
		int x = Packed.x(packed);
		int y = Packed.y(packed);
		for (int plane = 0; plane < 4; plane++)
		{
			int p = Packed.of(x, y, plane);
			if (!map.isBlocked(p))
			{
				return p;
			}
		}
		return packed;
	}

	/**
	 * The Wilderness on the surface, and the dungeons under it, whose caves run further east than
	 * the ditch line. The Slayer Tower's basement lies under that eastern strip, south of the caves,
	 * and is no part of it.
	 */
	static boolean inWilderness(int p)
	{
		int x = Packed.x(p);
		int y = Packed.y(p);
		if (y >= 9920 && y <= 10367)
		{
			return x >= 2944 && (x <= 3391 || (x <= 3455 && y >= 9984));
		}
		return x >= 2944 && x <= 3391 && y >= 3525 && y <= 3967;
	}

	/**
	 * Whether a search keeps out of the Wilderness: only when that is asked for and neither end
	 * lies in it. A search to or from a Wilderness tile that may not enter it can only fail, and
	 * only after looking at every tile it can reach.
	 */
	static boolean keepOut(boolean avoid, int start, int goal)
	{
		return avoid && !inWilderness(start) && !inWilderness(goal);
	}
}
