package com.slayersuite.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SearchBudgetTest
{
	static final long MB = 1L << 20;
	static final long RESERVE = SearchBudget.RESERVE_BYTES;
	static final int PER_TILE = SearchBudget.BYTES_PER_TILE;

	@Test
	public void aSmallHeapGetsASmallerSearchByDefault()
	{
		// the client's default heap
		assertEquals(SearchBudget.SMALL_HEAP, SearchBudget.cap(768 * MB));
		assertEquals(SearchBudget.SMALL_HEAP, SearchBudget.cap(512 * MB));
		assertEquals(SearchBudget.SMALL_HEAP, SearchBudget.cap(SearchBudget.SMALL_HEAP_BYTES - 1));
		assertEquals(SearchBudget.FULL, SearchBudget.cap(SearchBudget.SMALL_HEAP_BYTES));
		// a gigabyte, as the collector that keeps a survivor space back reports it, and as the others do
		assertEquals(SearchBudget.FULL, SearchBudget.cap(954 * MB));
		assertEquals(SearchBudget.FULL, SearchBudget.cap(1024 * MB));
		assertEquals(SearchBudget.FULL, SearchBudget.cap(4096 * MB));
		assertTrue(SearchBudget.SMALL_HEAP <= SearchBudget.FULL);
	}

	@Test
	public void headroomIsWhatTheHeapHasNotFilled()
	{
		// 768 MB at most, 500 MB claimed so far, 120 MB of that free: 380 MB in use
		assertEquals(388 * MB, SearchBudget.headroom(768 * MB, 500 * MB, 120 * MB));
		// the whole heap claimed and full
		assertEquals(0, SearchBudget.headroom(768 * MB, 768 * MB, 0));
		// the whole heap claimed, some of it free
		assertEquals(40 * MB, SearchBudget.headroom(768 * MB, 768 * MB, 40 * MB));
	}

	@Test
	public void withRoomTheWholeSearchRuns()
	{
		assertEquals(1_500_000, SearchBudget.fit(1_500_000, 400 * MB, 0));
		assertEquals(1_000_000, SearchBudget.fit(1_000_000, 200 * MB, 0));
		assertEquals(300_000, SearchBudget.fit(300_000, 100 * MB, 0));
		// just enough: the reserve, and room for every tile
		assertEquals(1_000_000, SearchBudget.fit(1_000_000, RESERVE + 1_000_000L * PER_TILE, 0));
	}

	@Test
	public void aNearlyFullHeapGetsASmallerSearch()
	{
		assertEquals(999_999, SearchBudget.fit(1_000_000, RESERVE + 1_000_000L * PER_TILE - 1, 0));
		assertEquals(500_000, SearchBudget.fit(1_000_000, RESERVE + 500_000L * PER_TILE, 0));
		assertEquals(500_000, SearchBudget.fit(1_500_000, RESERVE + 500_000L * PER_TILE, 0));
		assertEquals(SearchBudget.LEAST, SearchBudget.fit(1_000_000, RESERVE + (long) SearchBudget.LEAST * PER_TILE, 0));
		// a small search still fits where a large one has to shrink
		assertEquals(150_000, SearchBudget.fit(150_000, RESERVE + 500_000L * PER_TILE, 0));
	}

	@Test
	public void aFullHeapGetsNoSearch()
	{
		assertEquals(0, SearchBudget.fit(1_000_000, RESERVE + (long) SearchBudget.LEAST * PER_TILE - 1, 0));
		assertEquals(0, SearchBudget.fit(1_000_000, RESERVE, 0));
		assertEquals(0, SearchBudget.fit(1_000_000, RESERVE - 1, 0));
		assertEquals(0, SearchBudget.fit(1_000_000, 0, 0));
		assertEquals(0, SearchBudget.fit(1_000_000, -5 * MB, 0));
		assertEquals(0, SearchBudget.fit(300_000, 10 * MB, 0));
	}

	@Test
	public void whatTheBuffersAlreadyHoldCountsAsRoom()
	{
		// the buffers kept from the last search are part of what is in use, and the next search uses them again
		long held = 12 * MB;
		assertEquals(0, SearchBudget.fit(1_000_000, RESERVE, 0));
		assertEquals((int) (held / PER_TILE), SearchBudget.fit(1_000_000, RESERVE, held));
		assertEquals(1_000_000, SearchBudget.fit(1_000_000, RESERVE + 1_000_000L * PER_TILE - held, held));
		assertEquals(0, SearchBudget.fit(1_000_000, RESERVE - held, held));
		// a nonsense figure is no room at all
		assertEquals(0, SearchBudget.fit(1_000_000, RESERVE, -held));
	}

	@Test
	public void moreRoomNeverMeansASmallerSearch()
	{
		int last = 0;
		for (long headroom = 0; headroom <= 200 * MB; headroom += MB / 4)
		{
			int fit = SearchBudget.fit(1_500_000, headroom, 0);
			assertTrue(fit >= last);
			assertTrue(fit <= 1_500_000);
			assertTrue(fit == 0 || fit >= SearchBudget.LEAST);
			last = fit;
		}
		assertEquals(1_500_000, last);
	}

	@Test
	public void theDefaultSearchOnASmallHeapNeedsLittleOfIt()
	{
		// the whole default search, reserve included, fits in a tenth of the client's default heap
		long needed = RESERVE + (long) SearchBudget.SMALL_HEAP * PER_TILE;
		assertTrue(needed <= 768 * MB / 10);
		assertEquals(SearchBudget.SMALL_HEAP, SearchBudget.fit(SearchBudget.cap(768 * MB), needed, 0));
	}
}
