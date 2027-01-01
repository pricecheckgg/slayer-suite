package com.slayersuite.route;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The search as it stood in 0.8.14, before searches shared buffers: its own maps and its own heap
 * made afresh each time, the map asked for every tile's neighbours, the transport table asked
 * about every tile. Kept in the tests only, as the yardstick the search in Router has to match
 * tile for tile. The heap is a copy too: the order it gives tiles of equal promise decides which
 * of two equal routes is found.
 */
final class ReferenceSearch
{
	/** What a search found, in plain lists that can be compared. */
	static final class Found
	{
		final List<Integer> tiles;
		/** Each transport taken, with its index on the route. In words: the planner makes a ride anew for every plan. */
		final List<String> steps;
		final boolean reached;
		final int cost;

		Found(List<Integer> tiles, List<String> steps, boolean reached, int cost)
		{
			this.tiles = tiles;
			this.steps = steps;
			this.reached = reached;
			this.cost = cost;
		}

		static Found of(Router.Route r)
		{
			List<String> steps = new ArrayList<>();
			for (Router.Step s : r.steps)
			{
				steps.add(step(s.index, s.transport));
			}
			return new Found(new ArrayList<>(r.tiles), steps, r.reached, r.cost);
		}

		static String step(int index, Transport t)
		{
			return index + ": " + t.origin + " to " + t.destination + " in " + t.duration + ", " + t.kind + " " + t.label();
		}

		@Override
		public boolean equals(Object o)
		{
			if (!(o instanceof Found))
			{
				return false;
			}
			Found f = (Found) o;
			return reached == f.reached && cost == f.cost && tiles.equals(f.tiles) && steps.equals(f.steps);
		}

		@Override
		public int hashCode()
		{
			return tiles.hashCode() * 31 + cost;
		}

		@Override
		public String toString()
		{
			return (reached ? "reached" : "short") + " cost " + cost + ", " + tiles.size() + " tiles, ends " + tiles.get(tiles.size() - 1) + ", transports " + steps;
		}
	}

	private ReferenceSearch()
	{
	}

	static Found find(WorldMap map, TransportTable transports, Set<Transport> usable, int start, int target, int maxExpansions, long deadlineNanos, boolean avoidWilderness, int maxCost)
	{
		IntIntMap g = new IntIntMap(1 << 16);
		IntIntMap parent = new IntIntMap(1 << 16);
		Map<Integer, Transport> via = new HashMap<>();
		Heap open = new Heap(1 << 14);
		g.put(start, 0);
		open.push(Router.heuristic(start, target), start);
		int best = start;
		int bestH = Router.heuristic(start, target);
		boolean reached = false;
		int expanded = 0;
		while (!open.isEmpty())
		{
			int f = open.peekKey();
			int node = open.pop();
			int gn = g.get(node, Integer.MAX_VALUE);
			if (f > gn + Router.heuristic(node, target))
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
			int h = Router.heuristic(node, target);
			if (h < bestH)
			{
				bestH = h;
				best = node;
			}
			for (int nb : map.neighbours(node))
			{
				if (avoidWilderness && Router.inWilderness(nb))
				{
					continue;
				}
				int ng = gn + 1;
				if (ng < g.get(nb, Integer.MAX_VALUE))
				{
					g.put(nb, ng);
					parent.put(nb, node);
					via.remove(nb);
					open.push(ng + Router.heuristic(nb, target), nb);
				}
			}
			int nx = Packed.x(node);
			int ny = Packed.y(node);
			int nz = Packed.plane(node);
			for (int dx = -1; dx <= 1; dx++)
			{
				for (int dy = -1; dy <= 1; dy++)
				{
					if (dx == 0 && dy == 0)
					{
						continue;
					}
					int adj = Packed.of(nx + dx, ny + dy, nz);
					if (!map.isBlocked(adj) || (!transports.isStop(adj) && transports.from(adj).isEmpty()) || (avoidWilderness && Router.inWilderness(adj)))
					{
						continue;
					}
					int ng = gn + 1;
					if (ng < g.get(adj, Integer.MAX_VALUE))
					{
						g.put(adj, ng);
						parent.put(adj, node);
						via.remove(adj);
						open.push(ng + Router.heuristic(adj, target), adj);
					}
				}
			}
			for (Transport t : transports.from(node))
			{
				if (!usable.contains(t) || (avoidWilderness && Router.inWilderness(t.destination)))
				{
					continue;
				}
				int ng = gn + t.duration;
				if (ng < g.get(t.destination, Integer.MAX_VALUE))
				{
					g.put(t.destination, ng);
					parent.put(t.destination, node);
					via.put(t.destination, t);
					open.push(ng + Router.heuristic(t.destination, target), t.destination);
				}
			}
		}
		List<Integer> tiles = new ArrayList<>();
		List<String> steps = new ArrayList<>();
		for (int at = best; ; at = parent.get(at, Integer.MIN_VALUE))
		{
			tiles.add(at);
			if (at == start || parent.get(at, Integer.MIN_VALUE) == Integer.MIN_VALUE)
			{
				break;
			}
		}
		Collections.reverse(tiles);
		for (int i = 1; i < tiles.size(); i++)
		{
			Transport t = via.get(tiles.get(i));
			if (t != null && t.origin == tiles.get(i - 1))
			{
				steps.add(Found.step(i - 1, t));
			}
		}
		return new Found(tiles, steps, reached, g.get(best, 0));
	}

	/** The binary heap of (key, value) ints as 0.8.14 had it, smallest key first. */
	private static final class Heap
	{
		private int[] keys;
		private int[] vals;
		private int size;

		Heap(int capacity)
		{
			keys = new int[capacity];
			vals = new int[capacity];
		}

		boolean isEmpty()
		{
			return size == 0;
		}

		int peekKey()
		{
			return keys[0];
		}

		void push(int key, int val)
		{
			if (size == keys.length)
			{
				keys = java.util.Arrays.copyOf(keys, size * 2);
				vals = java.util.Arrays.copyOf(vals, size * 2);
			}
			int i = size++;
			while (i > 0)
			{
				int p = (i - 1) >>> 1;
				if (keys[p] <= key)
				{
					break;
				}
				keys[i] = keys[p];
				vals[i] = vals[p];
				i = p;
			}
			keys[i] = key;
			vals[i] = val;
		}

		int pop()
		{
			int out = vals[0];
			int key = keys[--size];
			int val = vals[size];
			int i = 0;
			while (true)
			{
				int l = 2 * i + 1;
				if (l >= size)
				{
					break;
				}
				int r = l + 1;
				int c = r < size && keys[r] < keys[l] ? r : l;
				if (keys[c] >= key)
				{
					break;
				}
				keys[i] = keys[c];
				vals[i] = vals[c];
				i = c;
			}
			if (size > 0)
			{
				keys[i] = key;
				vals[i] = val;
			}
			return out;
		}
	}
}
