package com.slayersuite.task;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SuperiorWatchTest
{
	private static final long T0 = 1_000_000L;

	@Test
	public void anotherPlayersSuperiorIsNotYours()
	{
		// it spawns nearby and the game says nothing to you
		SuperiorWatch<String> w = new SuperiorWatch<>();
		assertFalse(w.spawned("theirs", T0, 4));
		// much later your own appears: the old one is not taken for it
		assertNull(w.said(T0 + 60_000L));
		assertTrue(w.spawned("mine", T0 + 60_600L, 2));
	}

	@Test
	public void theSpawnThenTheLine()
	{
		SuperiorWatch<String> w = new SuperiorWatch<>();
		assertFalse(w.spawned("mine", T0, 1));
		assertEquals("mine", w.said(T0 + 600L));
		// it is claimed once
		assertNull(w.said(T0 + 700L));
	}

	@Test
	public void theLineThenTheSpawn()
	{
		SuperiorWatch<String> w = new SuperiorWatch<>();
		assertNull(w.said(T0));
		assertTrue(w.spawned("mine", T0 + 600L, 1));
		// the next one to spawn is somebody else's again
		assertFalse(w.spawned("theirs", T0 + 1_200L, 1));
	}

	@Test
	public void withTwoAtOnceTheNearestIsYours()
	{
		SuperiorWatch<String> w = new SuperiorWatch<>();
		assertFalse(w.spawned("theirs", T0, 9));
		assertFalse(w.spawned("mine", T0 + 100L, 1));
		assertEquals("mine", w.said(T0 + 600L));
	}

	@Test
	public void aLineWithNoSpawnInTimeClaimsNothingLater()
	{
		SuperiorWatch<String> w = new SuperiorWatch<>();
		assertNull(w.said(T0));
		assertFalse(w.spawned("theirs", T0 + SuperiorWatch.MATCH_MS + 1_000L, 1));
	}

	@Test
	public void oneThatLeftOrWasForgottenIsNotClaimed()
	{
		SuperiorWatch<String> w = new SuperiorWatch<>();
		assertFalse(w.spawned("gone", T0, 1));
		w.gone("gone");
		assertNull(w.said(T0 + 600L));
		w.clear();
		assertFalse(w.spawned("theirs", T0 + 10_000L, 1));
		w.clear();
		assertNull(w.said(T0 + 10_100L));
	}
}
