package com.slayersuite.route;

/**
 * How many tiles a search may look at, sized to the client's memory: fewer by default on a small
 * heap, fewer again when little of the heap is free, and none when so little is free that a
 * search would push the client into trouble. Plain arithmetic, so it is tested with plain numbers.
 */
final class SearchBudget
{
	/** Tiles a search may look at on a large heap. */
	static final int FULL = 1_500_000;
	/**
	 * The same on a small heap. Chosen from a survey: from 16 banks to each of the 663 Slayer
	 * locations with no teleports owned, for an account that meets every requirement and for one
	 * that meets none, 7,818 plans found a way, and the longest walk among them looked at
	 * 1,417,068 tiles. This limit keeps every one but the two longest, both to the Lithkren
	 * Vault; 1,000,000 would lose 64, to 13 locations.
	 */
	static final int SMALL_HEAP = 1_300_000;
	/** A heap under this is small. The client's default of 768 MB is; a gigabyte is not, however the collector counts it. */
	static final long SMALL_HEAP_BYTES = 900L << 20;
	/** Heap a search is allowed for each tile it may look at. The most any of those plans held was 17.8 bytes a tile. */
	static final int BYTES_PER_TILE = 24;
	/** Free heap a search leaves alone: the game goes on making things while the search runs. */
	static final long RESERVE_BYTES = 32L << 20;
	/** A search allowed fewer tiles than this is not run: it would find little, and there is hardly any room. */
	static final int LEAST = 25_000;

	private SearchBudget()
	{
	}

	/** Tiles a search may look at by default on a heap that can grow to this many bytes. */
	static int cap(long maxMemory)
	{
		return maxMemory < SMALL_HEAP_BYTES ? SMALL_HEAP : FULL;
	}

	/** Bytes of heap not in use: what the heap may still grow by, and what it has claimed and not filled. */
	static long headroom(long maxMemory, long totalMemory, long freeMemory)
	{
		return maxMemory - (totalMemory - freeMemory);
	}

	/**
	 * Tiles a search may look at now, at most the number wanted; 0 when it should not run.
	 *
	 * @param headroom bytes of heap not in use
	 * @param held bytes the buffers already hold from earlier searches, which the next one uses again at no cost
	 */
	static int fit(int wanted, long headroom, long held)
	{
		long room = headroom - RESERVE_BYTES + Math.max(0, held);
		if (room <= 0)
		{
			return 0;
		}
		long tiles = room / BYTES_PER_TILE;
		if (tiles >= wanted)
		{
			return wanted;
		}
		return tiles < LEAST ? 0 : (int) tiles;
	}
}
