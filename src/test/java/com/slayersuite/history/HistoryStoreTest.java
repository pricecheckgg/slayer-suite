package com.slayersuite.history;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** What the history reads, for whom. */
public class HistoryStoreTest
{
	@Test
	public void theTasksOfTheProfileInUseAreListed()
	{
		FakeStore store = new FakeStore();
		store.put(FakeStore.A, "history.abyssal-demons", "{\"kills\":120,\"activeMs\":3600000,\"slayerXp\":18000}");
		store.put(FakeStore.A, "history.dust-devils", "{\"kills\":0}");
		store.put(FakeStore.A, "ledger", "{\"kills\":999}");
		store.put(FakeStore.B, "history.hellhounds", "{\"kills\":50}");
		TaskHistory history = Histories.over(store);

		store.profile = FakeStore.A;
		List<TaskStats> a = history.all();
		assertEquals("a task with no kills is left out", 1, a.size());
		assertEquals("abyssal-demons", a.get(0).getKey());
		assertEquals(120, a.get(0).getKills());

		store.profile = FakeStore.B;
		List<TaskStats> b = history.all();
		assertEquals(1, b.size());
		assertEquals("hellhounds", b.get(0).getKey());
	}

	@Test
	public void oneTaskIsReadByItsKey()
	{
		FakeStore store = new FakeStore();
		store.put(FakeStore.A, "history.abyssal-demons", "{\"kills\":120}");
		store.put(FakeStore.B, "history.abyssal-demons", "{\"kills\":7}");
		TaskHistory history = Histories.over(store);
		store.profile = FakeStore.B;
		assertEquals(7, history.statsFor("abyssal-demons").getKills());
		assertNull(history.statsFor("hellhounds"));
	}

	@Test
	public void theLedgerOfTheProfileInUseIsRead()
	{
		FakeStore store = new FakeStore();
		store.put(FakeStore.A, "ledger", "{\"kills\":100,\"lootValue\":2500000,\"skips\":3}");
		TaskHistory history = Histories.over(store);
		store.profile = FakeStore.A;
		TaskHistory.LootSummary sum = history.lootSummary();
		assertEquals(100, sum.getLifeKills());
		assertEquals(2_500_000, sum.getLifeValue());
		assertEquals(3, sum.getSkips());
	}

	@Test
	public void withoutAProfileNothingIsListedAndNothingIsWritten()
	{
		FakeStore store = new FakeStore();
		store.put(FakeStore.A, "history.abyssal-demons", "{\"kills\":120}");
		store.put(FakeStore.A, "ledger", "{\"kills\":100}");
		TaskHistory history = Histories.over(store);
		assertTrue(history.all().isEmpty());
		assertNull(history.statsFor("abyssal-demons"));
		assertEquals(0, history.lootSummary().getLifeKills());
		assertTrue(store.writes.isEmpty());
	}
}
