package com.slayersuite.task;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * When the game's tables name a task, it is either a new assignment or one that was already running
 * when you logged in. The size saved for a running assignment tells them apart.
 */
public class NewAssignmentTest
{
	@Test
	public void afterNoTaskWithNoSizeSavedItIsNew()
	{
		// the usual case: the last task was finished, which dropped its size, and a master gives the next
		assertTrue(TaskTracker.newAssignment(false, 0, 140));
	}

	@Test
	public void afterNoTaskWithASizeSavedItWasAlreadyRunning()
	{
		// logging in mid-task: the saved size stands and nothing starts over
		assertFalse(TaskTracker.newAssignment(false, 140, 37));
		assertFalse("no kill yet", TaskTracker.newAssignment(false, 140, 140));
		assertFalse(TaskTracker.newAssignment(false, 1, 1));
	}

	@Test
	public void moreLeftThanTheSavedSizeMeansTheSizeIsFromAnEarlierAssignment()
	{
		// a count never goes up, so a saved 90 cannot belong to an assignment with 140 to go
		assertTrue(TaskTracker.newAssignment(false, 90, 140));
	}

	@Test
	public void straightAfterAnotherTaskItIsNew()
	{
		assertTrue(TaskTracker.newAssignment(true, 0, 140));
		assertTrue("whatever an earlier assignment of it left saved", TaskTracker.newAssignment(true, 180, 140));
	}
}
