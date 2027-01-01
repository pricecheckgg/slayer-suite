package com.slayersuite.history;

import com.slayersuite.task.AssignmentStarted;
import com.slayersuite.task.PointsSpent;
import com.slayersuite.task.TaskFinished;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * An assignment's totals are saved so that a login mid-task goes on where it was. Once the assignment is
 * over they must go, or the next assignment of the same task starts with the last one's kills, xp and loot.
 */
public class HistoryAssignmentTest
{
	private static final String A = FakeStore.A;

	private final FakeStore store = new FakeStore();
	private final TaskHistory history = Histories.over(store);

	public HistoryAssignmentTest()
	{
		store.profile = A;
		store.put(A, "history.abyssal-demons", "{\"kills\":120,\"activeMs\":3600000,\"tasksStarted\":4,\"tasksFinished\":3}");
		store.put(A, "assignments", "[{\"key\":\"abyssal-demons\",\"kills\":12,\"xp\":1800,\"gp\":30000,\"ms\":60000,\"items\":[[4151,1,2500000]],\"savedAt\":3000},"
			+ "{\"key\":\"dust-devils\",\"kills\":55,\"savedAt\":2000}]");
	}

	private boolean saved(String key)
	{
		String json = store.value(A, "assignments");
		return json != null && json.contains("\"key\":\"" + key + "\"");
	}

	@Test
	public void aLoginMidTaskGoesOnWithTheSavedTotals()
	{
		history.open(A, "abyssal-demons", "Abyssal demons");
		assertEquals(12, history.getAssignmentKills());
		assertEquals(1800, history.getAssignmentXp());
		assertEquals(30000, history.getAssignmentGp());
		assertEquals(1, history.topLoot(5).size());
	}

	@Test
	public void aFinishedAssignmentDoesNotComeBackOnTheNextOne()
	{
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.onTaskFinished(new TaskFinished("Abyssal demons", 15, 7));

		assertFalse("its saved totals go at once", saved("abyssal-demons"));
		assertTrue("a task in storage keeps its own", saved("dust-devils"));
		assertEquals("the completion card still reads them", 12, history.getAssignmentKills());

		// the minute save and the task change that follow must not put them back
		history.getCurrent().setSuperiors(1);
		history.flush();
		assertFalse(saved("abyssal-demons"));
		history.flushCurrent();
		assertFalse(saved("abyssal-demons"));
		assertTrue(saved("dust-devils"));

		// the same task is assigned again
		history.open(A, "abyssal-demons", "Abyssal demons");
		assertEquals(0, history.getAssignmentKills());
		assertEquals(0, history.getAssignmentXp());
		assertEquals(0, history.getAssignmentGp());
		assertTrue(history.topLoot(5).isEmpty());
		assertEquals(4, history.getCurrent().getTasksFinished());
	}

	@Test
	public void aSkippedAssignmentDoesNotComeBackEither()
	{
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.onPointsSpent(new PointsSpent(PointsSpent.Kind.SKIP, 30, "Abyssal demons", 270));
		history.flushCurrent();

		assertFalse(saved("abyssal-demons"));
		history.open(A, "abyssal-demons", "Abyssal demons");
		assertEquals(0, history.getAssignmentKills());
		assertEquals(1, history.getCurrent().getSkips());
	}

	@Test
	public void pointsSpentAtTheShopEndNothing()
	{
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.onPointsSpent(new PointsSpent(PointsSpent.Kind.OTHER, 400, null, 100));
		history.flushCurrent();
		assertTrue(saved("abyssal-demons"));
	}

	@Test
	public void aTaskThatGoesAwayUnfinishedKeepsItsTotals()
	{
		// put into storage, or replaced: nothing said it was over
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.flushCurrent();
		assertTrue(saved("abyssal-demons"));
		history.open(A, "abyssal-demons", "Abyssal demons");
		assertEquals(12, history.getAssignmentKills());
	}

	@Test
	public void aNewAssignmentStartsFromZeroAndIsCountedForItsOwnTask()
	{
		// the tracker posts TaskChanged first, so the new task is the one in memory when the start arrives
		history.open(A, "abyssal-demons", "Abyssal demons");
		assertEquals(12, history.getAssignmentKills());
		history.onAssignmentStarted(new AssignmentStarted("Abyssal demons", 140));

		assertEquals(0, history.getAssignmentKills());
		assertEquals(0, history.getAssignmentGp());
		assertTrue(history.topLoot(5).isEmpty());
		assertEquals(5, history.getCurrent().getTasksStarted());
		String json = store.value(A, "assignments");
		assertTrue(json, json.contains("{\"key\":\"abyssal-demons\",\"kills\":0,"));
	}

	@Test
	public void aNewAssignmentOfTheSameTaskIsSavedAgainAfterAFinish()
	{
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.onTaskFinished(new TaskFinished("Abyssal demons", 15, 7));
		assertFalse(saved("abyssal-demons"));
		// the count goes up on the same task without the name ever changing
		history.onAssignmentStarted(new AssignmentStarted("Abyssal demons", 140));
		assertTrue(saved("abyssal-demons"));
	}

	@Test
	public void savedAssignmentsAreNewestFirstAndAtMostThree()
	{
		List<TaskHistory.Assignment> saved = new ArrayList<>(Arrays.asList(assignment("a", 100), assignment("b", 300), assignment("c", 200)));

		List<TaskHistory.Assignment> more = TaskHistory.savedAfter(saved, assignment("d", 400), false, 3);
		assertEquals("d,b,c", keys(more));

		List<TaskHistory.Assignment> again = TaskHistory.savedAfter(saved, assignment("a", 500), false, 3);
		assertEquals("saving one again replaces it", "a,b,c", keys(again));
		assertEquals(500, again.get(0).savedAt);
	}

	@Test
	public void anAssignmentThatIsOverIsTakenOutAndTheOthersStay()
	{
		List<TaskHistory.Assignment> saved = Arrays.asList(assignment("a", 100), assignment("b", 300), assignment("c", 200));
		assertEquals("b,c", keys(TaskHistory.savedAfter(saved, assignment("a", 999), true, 3)));
		assertEquals("c,a", keys(TaskHistory.savedAfter(saved, assignment("b", 999), true, 3)));
		assertEquals("one never saved changes nothing", "b,c,a", keys(TaskHistory.savedAfter(saved, assignment("x", 999), true, 3)));
		assertEquals("", keys(TaskHistory.savedAfter(new ArrayList<>(), assignment("x", 1), true, 3)));
	}

	private static TaskHistory.Assignment assignment(String key, long savedAt)
	{
		TaskHistory.Assignment a = new TaskHistory.Assignment();
		a.key = key;
		a.savedAt = savedAt;
		return a;
	}

	private static String keys(List<TaskHistory.Assignment> list)
	{
		List<String> keys = new ArrayList<>();
		for (TaskHistory.Assignment a : list)
		{
			keys.add(a.key);
		}
		return String.join(",", keys);
	}
}
