package com.slayersuite.history;

import java.util.List;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.RuneScapeProfileChanged;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

/** The list of every stored task is asked for on a timer by two threads. It must not be parsed again each time. */
public class HistoryAllTest
{
	private static final String A = FakeStore.A;
	private static final String B = FakeStore.B;

	private final FakeStore store = new FakeStore();
	private final TaskHistory history = Histories.over(store);

	public HistoryAllTest()
	{
		store.profile = A;
		store.put(A, "history.abyssal-demons", "{\"kills\":120,\"activeMs\":3600000}");
		store.put(A, "history.dust-devils", "{\"kills\":80,\"activeMs\":1800000}");
		store.put(A, "history.hellhounds", "{\"kills\":0}");
		store.put(B, "history.gargoyles", "{\"kills\":5}");
	}

	@Test
	public void theStoredTasksAreReadOnce()
	{
		assertEquals(2, history.all().size());
		int reads = store.reads;
		int listings = store.listings;
		for (int i = 0; i < 100; i++)
		{
			assertEquals(2, history.all().size());
		}
		assertEquals("values read again", reads, store.reads);
		assertEquals("keys listed again", listings, store.listings);
	}

	@Test
	public void whatACallerDoesToItsListDoesNotReachTheNextCaller()
	{
		// the side panel sorts its list, adds the running task and drops entries
		List<TaskStats> first = history.all();
		first.get(0).setKills(0);
		first.get(1).setName("changed");
		first.clear();

		List<TaskStats> second = history.all();
		assertEquals(2, second.size());
		long kills = 0;
		for (TaskStats t : second)
		{
			kills += t.getKills();
			assertTrue(t.getName() == null);
		}
		assertEquals(200, kills);
		assertNotSame(first, second);
	}

	@Test
	public void aSaveIsSeenByTheNextCall()
	{
		assertEquals(2, history.all().size());
		history.open(A, "hellhounds", "Hellhounds");
		history.getCurrent().setKills(33);
		history.flush();

		List<TaskStats> all = history.all();
		assertEquals(3, all.size());
		long hellhounds = 0;
		for (TaskStats t : all)
		{
			if ("hellhounds".equals(t.getKey()))
			{
				hellhounds = t.getKills();
			}
		}
		assertEquals(33, hellhounds);
	}

	@Test
	public void anotherProfileGetsItsOwnList()
	{
		assertEquals(2, history.all().size());
		store.profile = B;
		List<TaskStats> b = history.all();
		assertEquals(1, b.size());
		assertEquals("gargoyles", b.get(0).getKey());

		history.onRuneScapeProfileChanged(new RuneScapeProfileChanged(B, A));
		store.profile = A;
		assertEquals(2, history.all().size());
	}

	@Test
	public void aTaskChangedFromOutsideIsReadAgain()
	{
		assertEquals(2, history.all().size());
		store.put(A, "history.hellhounds", "{\"kills\":12}");
		ConfigChanged changed = new ConfigChanged();
		changed.setGroup("slayersuite");
		changed.setProfile(A);
		changed.setKey("history.hellhounds");
		history.onConfigChanged(changed);
		assertEquals(3, history.all().size());

		// a setting of the plugin is not a stored task: nothing is read again for it
		int listings = store.listings;
		ConfigChanged setting = new ConfigChanged();
		setting.setGroup("slayersuite");
		setting.setKey("historyChat");
		history.onConfigChanged(setting);
		history.all();
		assertEquals(listings, store.listings);
	}
}
