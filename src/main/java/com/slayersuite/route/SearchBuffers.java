package com.slayersuite.route;

import java.util.Arrays;

/**
 * What a search writes while it runs: for every tile it has seen, the cost to get there and the
 * step that led there; the open list; and the transports it rode. A search used to make all of
 * this afresh, a few hundred megabytes for a far pin. Kept here, it is made once and used again.
 *
 * Tiles are kept in squares of 16 by 16 on one floor, and only the squares a search enters take
 * memory: five bytes a tile, in arrays of about a kilobyte, with nothing copied as a search grows.
 *
 * One thread owns a SearchBuffers and only that thread may hand it to a search. A route never
 * points into it, so the next search is free to overwrite everything.
 */
final class SearchBuffers
{
	/** The cost of a tile the search has not reached. */
	static final int UNSEEN = Integer.MAX_VALUE;
	/** How a tile was reached: not at all (it is the start), by a step (1 to 9, see Router.step), or by a transport. */
	static final byte START = 0;
	static final byte RIDE = 10;
	/** What is known about a tile before any search: a transport leaves it, or a stop that cannot be stood on is one step away. */
	static final int LEAVES = 1;
	static final int BESIDE_SOLID = 2;

	private static final int BITS = 4;
	private static final int SIDE = 1 << BITS;
	private static final int LOW = SIDE - 1;
	private static final int SQUARE_TILES = SIDE * SIDE;
	/** The bits of a packed tile that say which square it is in. */
	private static final int SQUARE_MASK = ~(LOW | (LOW << 15));
	/** Bytes a square takes: an int and a byte for each tile, and two array headers. */
	static final int SQUARE_BYTES = SQUARE_TILES * 5 + 32;
	private static final int FIRST_SQUARES = 64;
	private static final int FIRST_OPEN = 1024;
	private static final int FIRST_RIDES = 32;

	/** Square key to its place in costs and ways. */
	private IntIntMap squares;
	private int[][] costs;
	private byte[][] ways;
	/** Squares the search under way has entered. */
	private int used;
	/** Squares that have their arrays, from any search since the last release; the first ones in costs and ways. */
	private int held;
	/** The square looked at last: a search asks about the same one many times in a row. */
	private int lastKey = -1;
	private int[] lastCosts;
	private byte[] lastWays;

	private IntHeap open;
	/** Where the neighbours of the tile being looked at are written. */
	private int[] around;

	/** Tile reached by a transport to its place in rideBy and rideFrom. */
	private IntIntMap rides;
	private Transport[] rideBy;
	private int[] rideFrom;
	private int rideCount;

	/** Tile to LEAVES and BESIDE_SOLID, for the map and the table it was made from. */
	private IntIntMap marks;
	private WorldMap marksMap;
	private TransportTable marksTable;

	/** Tiles the last search looked at; one more than its limit when it stopped there. */
	int expanded;

	/** Wipes what the last search left, whatever state it ended in, ready for a search over this map and these transports. */
	void begin(WorldMap map, TransportTable table)
	{
		if (around == null)
		{
			// made first and kept last, so running out of memory half way leaves nothing half made
			IntIntMap s = new IntIntMap(FIRST_SQUARES);
			int[][] c = new int[FIRST_SQUARES][];
			byte[][] w = new byte[FIRST_SQUARES][];
			IntHeap o = new IntHeap(FIRST_OPEN);
			IntIntMap r = new IntIntMap(FIRST_RIDES);
			Transport[] by = new Transport[FIRST_RIDES];
			int[] from = new int[FIRST_RIDES];
			int[] a = new int[8];
			squares = s;
			costs = c;
			ways = w;
			held = 0;
			open = o;
			rides = r;
			rideBy = by;
			rideFrom = from;
			around = a;
		}
		squares.clear();
		used = 0;
		lastKey = -1;
		lastCosts = null;
		lastWays = null;
		open.clear();
		rides.clear();
		rideCount = 0;
		expanded = 0;
		if (marks == null || marksMap != map || marksTable != table)
		{
			// the old marks go before the new are made, so the two are never held together
			marks = null;
			marks = markTiles(map, table);
			marksMap = map;
			marksTable = table;
		}
	}

	/** Lets go of everything. Makes nothing, so it is safe when memory has just run out; the next search starts small again. */
	void release()
	{
		squares = null;
		costs = null;
		ways = null;
		used = 0;
		held = 0;
		lastKey = -1;
		lastCosts = null;
		lastWays = null;
		open = null;
		around = null;
		rides = null;
		rideBy = null;
		rideFrom = null;
		rideCount = 0;
		marks = null;
		marksMap = null;
		marksTable = null;
	}

	/** Bytes held for the next search, near enough: the squares, and the tables that find them. */
	long heldBytes()
	{
		if (around == null)
		{
			return 0;
		}
		long bytes = (long) held * SQUARE_BYTES + 8L * costs.length + 8L * squares.capacity() + 8L * open.capacity();
		return marks == null ? bytes : bytes + 8L * marks.capacity();
	}

	IntHeap open()
	{
		return open;
	}

	int[] around()
	{
		return around;
	}

	/** LEAVES and BESIDE_SOLID for a tile; 0 for nearly all of them. */
	int mark(int tile)
	{
		return marks.get(tile, 0);
	}

	private static int key(int tile)
	{
		return (tile & SQUARE_MASK) >>> BITS;
	}

	private static int at(int tile)
	{
		return (tile & LOW) | (((tile >>> 15) & LOW) << BITS);
	}

	/** True when the search has entered the tile's square; that square is then the one looked at last. */
	private boolean look(int tile)
	{
		int key = key(tile);
		if (key == lastKey)
		{
			return true;
		}
		int s = squares.get(key, -1);
		if (s < 0)
		{
			return false;
		}
		lastKey = key;
		lastCosts = costs[s];
		lastWays = ways[s];
		return true;
	}

	/** The cost to reach a tile, or UNSEEN. */
	int cost(int tile)
	{
		return look(tile) ? lastCosts[at(tile)] : UNSEEN;
	}

	/** How a tile was reached: START, a step, or RIDE. */
	byte way(int tile)
	{
		if (!look(tile))
		{
			return START;
		}
		int i = at(tile);
		return lastCosts[i] == UNSEEN ? START : lastWays[i];
	}

	/** Notes a way to a tile when it costs less than any known. True when it did: the tile then belongs on the open list. */
	boolean improve(int tile, int cost, byte way)
	{
		if (!look(tile))
		{
			int key = key(tile);
			int s = enter(key);
			lastKey = key;
			lastCosts = costs[s];
			lastWays = ways[s];
		}
		int i = at(tile);
		if (cost >= lastCosts[i])
		{
			return false;
		}
		lastCosts[i] = cost;
		lastWays[i] = way;
		return true;
	}

	/** Takes the next square for this key, with arrays left by an earlier search when there are any. */
	private int enter(int key)
	{
		int s = used;
		if (s == costs.length)
		{
			int[][] c = Arrays.copyOf(costs, s * 2);
			byte[][] w = Arrays.copyOf(ways, s * 2);
			costs = c;
			ways = w;
		}
		if (s == held)
		{
			int[] c = new int[SQUARE_TILES];
			byte[] w = new byte[SQUARE_TILES];
			costs[s] = c;
			ways[s] = w;
			held = s + 1;
		}
		// the steps need no wiping: one is only read where a cost has been written
		Arrays.fill(costs[s], UNSEEN);
		squares.put(key, s);
		used = s + 1;
		return s;
	}

	/** Notes the transport that reached a tile, and where it was taken. */
	void rode(int tile, Transport by, int from)
	{
		int i = rides.get(tile, -1);
		if (i < 0)
		{
			i = rideCount;
			if (i == rideBy.length)
			{
				Transport[] b = Arrays.copyOf(rideBy, i * 2);
				int[] f = Arrays.copyOf(rideFrom, i * 2);
				rideBy = b;
				rideFrom = f;
			}
			rides.put(tile, i);
			rideCount = i + 1;
		}
		rideBy[i] = by;
		rideFrom[i] = from;
	}

	/** The transport that reached a tile, or null. */
	Transport rideTo(int tile)
	{
		int i = rides.get(tile, -1);
		return i < 0 ? null : rideBy[i];
	}

	/** The tile the transport that reached this one was taken from. */
	int rideFrom(int tile)
	{
		int i = rides.get(tile, -1);
		return i < 0 ? Integer.MIN_VALUE : rideFrom[i];
	}

	/**
	 * Marks the few tiles where a search has more to do than step: those a transport leaves, and
	 * those beside a stop or an origin that is solid in the map. Every other tile then costs one
	 * lookup in a small table, where it used to cost a question to the transport table for the
	 * tile and for each solid tile around it.
	 */
	private static IntIntMap markTiles(WorldMap map, TransportTable table)
	{
		IntIntMap out = new IntIntMap(table.size());
		for (Transport t : table.all())
		{
			int origin = t.origin;
			boolean leaves = !table.from(origin).isEmpty();
			if (leaves)
			{
				out.put(origin, out.get(origin, 0) | LEAVES);
			}
			if ((leaves || table.isStop(origin)) && map.isBlocked(origin))
			{
				int x = Packed.x(origin);
				int y = Packed.y(origin);
				int z = Packed.plane(origin);
				for (int dx = -1; dx <= 1; dx++)
				{
					for (int dy = -1; dy <= 1; dy++)
					{
						if (dx != 0 || dy != 0)
						{
							int beside = Packed.of(x + dx, y + dy, z);
							out.put(beside, out.get(beside, 0) | BESIDE_SOLID);
						}
					}
				}
			}
		}
		return out;
	}
}
