package com.slayersuite.task;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The search for the value that holds a task's kill count reads every varbit on the client thread.
 * It must stay off in normal play and run only in the one case that has no other counter.
 */
public class CountSearchTest
{
	private static final int NONE = -1;

	@Test
	public void aTaskTheTablesNameNeedsNoSearch()
	{
		// the usual new assignment: the chat line came first, and a tick later the tables name the task
		assertFalse(TaskTracker.countSearchNeeded(false, false, NONE, NONE, 0, 140));
		assertFalse(TaskTracker.countSearchNeeded(false, false, NONE, NONE, 140, 140));
	}

	@Test
	public void theStandardValueHoldingTheCountNeedsNoSearch()
	{
		assertFalse("matched when the chat line came", TaskTracker.countSearchNeeded(true, true, NONE, NONE, 140, 140));
		assertFalse("matched a tick later", TaskTracker.countSearchNeeded(true, false, NONE, NONE, 140, 140));
		assertFalse("counting from it already, some kills in", TaskTracker.countSearchNeeded(true, true, NONE, NONE, 137, 140));
	}

	@Test
	public void aCounterFoundBeforeNeedsNoSearch()
	{
		assertFalse(TaskTracker.countSearchNeeded(true, false, 4258, NONE, 0, 140));
		assertFalse(TaskTracker.countSearchNeeded(true, false, NONE, 15776, 0, 140));
	}

	@Test
	public void aTaskKnownFromChatAloneWithNothingCountingIsSearched()
	{
		assertTrue(TaskTracker.countSearchNeeded(true, false, NONE, NONE, 0, 140));
		assertTrue(TaskTracker.countSearchNeeded(true, false, NONE, NONE, 12, 140));
	}
}
