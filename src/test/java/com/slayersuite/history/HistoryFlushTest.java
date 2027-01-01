package com.slayersuite.history;

import com.slayersuite.task.AssignmentStarted;
import com.slayersuite.task.PointsSpent;
import com.slayersuite.task.TaskFinished;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** flush() is what the plugin calls as it stops and as the client closes. */
public class HistoryFlushTest
{
	private static final String A = FakeStore.A;
	private static final String TASK = "history.abyssal-demons";

	private final FakeStore store = new FakeStore();
	private final TaskHistory history = Histories.over(store);

	public HistoryFlushTest()
	{
		store.profile = A;
		store.put(A, TASK, "{\"kills\":120,\"activeMs\":3600000}");
		store.put(A, "assignments", "[{\"key\":\"abyssal-demons\",\"kills\":40,\"savedAt\":1000}]");
		store.put(A, "ledger", "{\"kills\":1000}");
	}

	@Test
	public void whatWasMeasuredIsWrittenAndNothingInMemoryChanges()
	{
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.getCurrent().setSuperiors(2);
		history.onPointsSpent(new PointsSpent(PointsSpent.Kind.OTHER, 50, null, 10));
		store.writes.clear();

		history.flush();

		assertTrue(store.value(A, TASK), store.value(A, TASK).contains("\"superiors\":2"));
		assertTrue(store.writes.contains(A + " " + TASK));
		assertTrue(store.writes.contains(A + " assignments"));
		assertTrue(store.writes.contains(A + " ledger"));
		assertNotNull(history.getCurrent());
		assertEquals(2, history.getCurrent().getSuperiors());
		assertEquals(40, history.getAssignmentKills());
		assertEquals(1000, history.lootSummary().getLifeKills());
	}

	@Test
	public void withNothingNewTheStatsAreNotWrittenAgain()
	{
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.flush();
		store.writes.clear();

		history.flush();

		assertTrue(store.writes.toString(), store.writes.isEmpty());
	}

	@Test
	public void theLedgerIsWrittenWhenThereIsNoTask()
	{
		// points spent between tasks, or a drop of the last task picked up after it ended
		history.onPointsSpent(new PointsSpent(PointsSpent.Kind.OTHER, 50, null, 10));
		store.writes.clear();

		history.flush();

		assertEquals(1, store.writes.size());
		assertEquals(A + " ledger", store.writes.get(0));
	}

	@Test
	public void nothingIsWrittenWhileTheHistoryIsLocked()
	{
		// a write tells every plugin of the change; the side panel waits for this lock on the Swing thread
		store.lock = history;
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.getCurrent().setSuperiors(2);
		history.onPointsSpent(new PointsSpent(PointsSpent.Kind.SKIP, 30, "Abyssal demons", 270));
		history.onPointsSpent(new PointsSpent(PointsSpent.Kind.OTHER, 50, null, 220));
		history.onTaskFinished(new TaskFinished("Abyssal demons", 15, 7));
		history.onAssignmentStarted(new AssignmentStarted("Abyssal demons", 140));
		history.flush();
		history.flushCurrent();

		assertTrue(store.writes.contains(A + " ledger"));
		assertTrue(store.writes.contains(A + " assignments"));
		assertTrue(store.writes.contains(A + " " + TASK));
		assertEquals(0, store.writesUnderLock);
	}

	@Test
	public void stoppingThePluginAfterAFlushLosesNothing()
	{
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.getCurrent().setSuperiors(2);

		history.flush();
		history.reset();

		assertTrue(store.value(A, TASK).contains("\"superiors\":2"));
		assertEquals("read again when the plugin is turned back on", 2, history.statsFor("abyssal-demons").getSuperiors());
	}
}
