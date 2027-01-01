package com.slayersuite.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.BeforeClass;
import org.junit.Test;

public class SearchThreadTest
{
	static WorldMap map;
	static TransportTable table;
	static Set<Transport> all;

	@BeforeClass
	public static void load()
	{
		map = WorldMap.load();
		table = TransportTable.load();
		all = new HashSet<>(table.all());
	}

	/** What a task saw on the search thread. */
	static final class Seen
	{
		Thread thread;
		SearchBuffers buffers;
		long heldBefore;
		long heldAfter;
		boolean reached;
	}

	private static Seen search()
	{
		Seen seen = new Seen();
		seen.thread = Thread.currentThread();
		seen.buffers = SearchThread.buffers();
		seen.heldBefore = seen.buffers.heldBytes();
		Router.Route r = Router.find(map, table, all, Packed.of(3222, 3218, 0), Packed.of(3164, 3487, 0), 300_000, System.nanoTime() + 60_000_000_000L, true, Integer.MAX_VALUE, seen.buffers);
		seen.reached = r.reached;
		seen.heldAfter = seen.buffers.heldBytes();
		return seen;
	}

	@Test
	public void searchesRunOnOneThreadThatOwnsTheBuffers() throws Exception
	{
		ExecutorService executor = SearchThread.executor(60_000);
		try
		{
			Seen first = executor.submit(SearchThreadTest::search).get(30, TimeUnit.SECONDS);
			Seen second = executor.submit(SearchThreadTest::search).get(30, TimeUnit.SECONDS);
			assertTrue(first.reached && second.reached);
			assertEquals(SearchThread.NAME, first.thread.getName());
			assertTrue(first.thread.isDaemon());
			assertEquals(Thread.MIN_PRIORITY, first.thread.getPriority());
			assertSame("one thread runs every search", first.thread, second.thread);
			assertSame("and each search gets that thread's buffers", first.buffers, second.buffers);
			assertEquals(0, first.heldBefore);
			assertTrue(first.heldAfter > 0);
			assertEquals("the second search found the first one's buffers waiting", first.heldAfter, second.heldBefore);
			assertEquals("and needed nothing more", first.heldAfter, second.heldAfter);
			// no other thread can come by them: this one is handed buffers of its own, new each time
			SearchBuffers mine = SearchThread.buffers();
			assertNotSame(first.buffers, mine);
			assertNotSame(mine, SearchThread.buffers());
			assertEquals(0, mine.heldBytes());
		}
		finally
		{
			executor.shutdownNow();
		}
	}

	@Test
	public void anIdleThreadEndsAndItsBuffersGoWithIt() throws Exception
	{
		ExecutorService executor = SearchThread.executor(150);
		try
		{
			Seen first = executor.submit(SearchThreadTest::search).get(30, TimeUnit.SECONDS);
			assertTrue(first.heldAfter > 0);
			Thread thread = first.thread;
			WeakReference<SearchBuffers> buffers = new WeakReference<>(first.buffers);
			first = null;
			thread.join(30_000);
			assertFalse("the search thread ends once it has been idle long enough", thread.isAlive());
			thread = null;
			// nothing but the thread held them
			for (int i = 0; i < 100 && buffers.get() != null; i++)
			{
				System.gc();
				Thread.sleep(50);
			}
			assertNull("the buffers of a thread that ended can be collected", buffers.get());
			// the next search gets a new thread, which starts with none
			Seen next = executor.submit(SearchThreadTest::search).get(30, TimeUnit.SECONDS);
			assertEquals(SearchThread.NAME, next.thread.getName());
			assertEquals(0, next.heldBefore);
			assertTrue(next.reached && next.heldAfter > 0);
		}
		finally
		{
			executor.shutdownNow();
		}
	}

	@Test
	public void tasksRunInOrderAndACancelledOneDoesNotHoldUpTheNext() throws Exception
	{
		ExecutorService executor = SearchThread.executor(60_000);
		try
		{
			// a search that would take a long while, cancelled the way the route service cancels a stale one
			java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
			java.util.concurrent.Future<Router.Route> slow = executor.submit(() ->
			{
				started.countDown();
				Router.Route last = null;
				for (int i = 0; i < 200 && !Thread.currentThread().isInterrupted(); i++)
				{
					last = Router.find(map, table, all, Packed.of(3164, 3487, 0), Packed.of(2267, 10010, 0), 1_500_000, System.nanoTime() + 60_000_000_000L, true, Integer.MAX_VALUE, SearchThread.buffers());
				}
				return last;
			});
			assertTrue(started.await(30, TimeUnit.SECONDS));
			java.util.concurrent.Future<Seen> next = executor.submit(SearchThreadTest::search);
			slow.cancel(true);
			Seen seen = next.get(60, TimeUnit.SECONDS);
			assertTrue("the search after a cancelled one finds its way with the same buffers", seen.reached);
			Router.Route fresh = Router.find(map, table, all, Packed.of(3222, 3218, 0), Packed.of(3164, 3487, 0), 300_000, System.nanoTime() + 60_000_000_000L, true, Integer.MAX_VALUE);
			Router.Route again = executor.submit(() -> Router.find(map, table, all, Packed.of(3222, 3218, 0), Packed.of(3164, 3487, 0), 300_000, System.nanoTime() + 60_000_000_000L, true, Integer.MAX_VALUE, SearchThread.buffers())).get(30, TimeUnit.SECONDS);
			assertEquals(ReferenceSearch.Found.of(fresh), ReferenceSearch.Found.of(again));
		}
		finally
		{
			executor.shutdownNow();
		}
	}
}
