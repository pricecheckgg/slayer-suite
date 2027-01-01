package com.slayersuite.route;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The thread route searches run on, and the owner of the buffers they write into. The buffers are
 * a field of the thread, handed only to code running on it, so no other thread can come by them.
 * A thread with no work for a while ends, and its buffers go with it; the next search gets a new
 * thread that starts with none.
 */
final class SearchThread extends Thread
{
	static final String NAME = "slayer-suite-route";

	private final SearchBuffers buffers = new SearchBuffers();

	private SearchThread(Runnable work)
	{
		super(work, NAME);
		setDaemon(true);
		// the game comes first on a machine with few cores
		setPriority(Thread.MIN_PRIORITY);
	}

	/** The calling thread's buffers. Any other thread has none to share, and gets ones of its own. */
	static SearchBuffers buffers()
	{
		Thread t = Thread.currentThread();
		return t instanceof SearchThread ? ((SearchThread) t).buffers : new SearchBuffers();
	}

	/** Runs tasks one at a time, in the order given, on a search thread that ends after this long without work. */
	static ExecutorService executor(long idleMs)
	{
		ThreadPoolExecutor one = new ThreadPoolExecutor(1, 1, idleMs, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), SearchThread::new);
		one.allowCoreThreadTimeOut(true);
		return one;
	}
}
