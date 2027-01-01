package com.slayersuite.history;

import com.slayersuite.task.PointsSpent;
import net.runelite.api.GameState;
import net.runelite.api.events.GameStateChanged;
import net.runelite.client.events.RuneScapeProfileChanged;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Two accounts in one client. What was read for one must never be counted on, or saved, for the other:
 * each value goes back to the profile it was read for, whichever profile is in use by then.
 */
public class HistoryAccountTest
{
	private static final String A = FakeStore.A;
	private static final String B = FakeStore.B;
	private static final String TASK = "history.abyssal-demons";

	private final FakeStore store = new FakeStore();
	private final TaskHistory history = Histories.over(store);

	public HistoryAccountTest()
	{
		store.put(A, TASK, "{\"kills\":120,\"activeMs\":3600000,\"tasksFinished\":2}");
		store.put(A, "assignments", "[{\"key\":\"abyssal-demons\",\"kills\":40,\"xp\":6000,\"gp\":90000,\"ms\":1200000,\"savedAt\":1000}]");
		store.put(A, "ledger", "{\"kills\":1000,\"lootValue\":5000000}");
		store.put(B, TASK, "{\"kills\":7,\"activeMs\":300000}");
		store.put(B, "assignments", "[{\"key\":\"abyssal-demons\",\"kills\":7,\"savedAt\":2000}]");
		store.put(B, "ledger", "{\"kills\":7,\"lootValue\":1000}");
	}

	private void everyWriteWentTo(String profile)
	{
		for (String write : store.writes)
		{
			assertTrue("written to the wrong account: " + write, write.startsWith(profile + " "));
		}
	}

	@Test
	public void theLastAccountsTaskIsSavedToItsOwnProfileWhenTheNextAccountsTaskArrives()
	{
		store.profile = A;
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.getCurrent().setTasksFinished(3);
		String stats = store.value(B, TASK);
		String assignments = store.value(B, "assignments");
		String ledger = store.value(B, "ledger");

		// B is logged in and the first tick names B's task: the task in memory is saved and replaced
		store.profile = B;
		history.flushCurrent();

		assertEquals("B's history for the task", stats, store.value(B, TASK));
		assertEquals("B's saved assignments", assignments, store.value(B, "assignments"));
		assertEquals("B's ledger", ledger, store.value(B, "ledger"));
		assertTrue(store.value(A, TASK), store.value(A, TASK).contains("\"tasksFinished\":3"));
		assertTrue(store.writes.contains(A + " " + TASK));
		assertTrue(store.writes.contains(A + " assignments"));
		everyWriteWentTo(A);
		assertFalse("the profile a value was read for is not part of the value", store.value(A, TASK).contains("rsprofile"));
	}

	@Test
	public void aProfileChangeKeepsNothingOfTheLastAccount()
	{
		store.profile = A;
		history.open(A, "abyssal-demons", "Abyssal demons");
		assertEquals(120, history.getCurrent().getKills());
		assertEquals("the running assignment is restored", 40, history.getAssignmentKills());
		assertEquals(1000, history.lootSummary().getLifeKills());

		store.profile = B;
		history.onRuneScapeProfileChanged(new RuneScapeProfileChanged(A, B));

		assertNull(history.getCurrent());
		assertNull(history.snapshot());
		assertEquals(0, history.getAssignmentKills());
		assertEquals(0, history.getAssignmentXp());
		assertEquals(0, history.getAssignmentGp());
		assertEquals(0, history.getAssignmentMs());
		assertEquals(7, history.lootSummary().getLifeKills());
		assertTrue("nothing is written when the profile changes", store.writes.isEmpty());

		// the tracker names the task again and it is read for the account now logged in
		history.open(B, "abyssal-demons", "Abyssal demons");
		assertEquals(7, history.getCurrent().getKills());
		assertEquals(7, history.getAssignmentKills());
	}

	@Test
	public void leavingTheGameSavesToTheAccountsOwnProfileAndKeepsItsTaskForItsReturn()
	{
		store.profile = A;
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.getCurrent().setSuperiors(5);

		GameStateChanged logout = new GameStateChanged();
		logout.setGameState(GameState.LOGIN_SCREEN);
		history.onGameStateChanged(logout);

		assertTrue(store.value(A, TASK), store.value(A, TASK).contains("\"superiors\":5"));
		assertTrue("the assignment's totals are saved too", store.writes.contains(A + " assignments"));
		everyWriteWentTo(A);
		assertNotNull("the same account may log back in", history.getCurrent());
		assertEquals(40, history.getAssignmentKills());
	}

	@Test
	public void aLedgerReadOnTheLoginScreenIsNotUsedForTheNextAccount()
	{
		// after A logs out its profile stays the one in use, and the Loot tab reads the ledger again
		store.profile = A;
		assertEquals(1000, history.lootSummary().getLifeKills());
		String ledgerOfA = store.value(A, "ledger");

		store.profile = B;
		assertEquals(7, history.lootSummary().getLifeKills());
		history.onPointsSpent(new PointsSpent(PointsSpent.Kind.OTHER, 50, null, 10));

		String ledgerOfB = store.value(B, "ledger");
		assertTrue(ledgerOfB, ledgerOfB.contains("\"kills\":7") && ledgerOfB.contains("\"otherPoints\":50"));
		assertEquals(ledgerOfA, store.value(A, "ledger"));
		everyWriteWentTo(B);
	}

	@Test
	public void aLedgerInMemoryIsSavedToTheProfileItWasReadFor()
	{
		store.profile = A;
		history.onPointsSpent(new PointsSpent(PointsSpent.Kind.OTHER, 50, null, 10));
		assertTrue(store.value(A, "ledger").contains("\"otherPoints\":50"));
		String ledgerOfB = store.value(B, "ledger");
		store.writes.clear();

		// the profile in use changes while A's ledger is still the one in memory
		store.profile = B;
		history.flush();

		assertEquals(ledgerOfB, store.value(B, "ledger"));
		assertTrue(store.value(A, "ledger").contains("\"kills\":1000"));
		everyWriteWentTo(A);
		assertFalse("the profile a value was read for is not part of the value", store.value(A, "ledger").contains("rsprofile"));
	}

	@Test
	public void statsReadBeforeAnAccountHasAProfileAreNotWrittenToOne()
	{
		history.open(null, "abyssal-demons", "Abyssal demons");
		history.getCurrent().setSuperiors(1);

		store.profile = B;
		history.flush();
		history.flushCurrent();

		assertEquals("{\"kills\":7,\"activeMs\":300000}", store.value(B, TASK));
		for (String write : store.writes)
		{
			assertTrue(write, write.endsWith(" ledger"));
		}
	}

	@Test
	public void resetKeepsNothing()
	{
		store.profile = A;
		history.open(A, "abyssal-demons", "Abyssal demons");
		history.lootSummary();

		history.reset();

		assertNull(history.getCurrent());
		assertEquals(0, history.getAssignmentKills());
		assertTrue(store.writes.isEmpty());
		store.profile = B;
		assertEquals(7, history.lootSummary().getLifeKills());
	}
}
