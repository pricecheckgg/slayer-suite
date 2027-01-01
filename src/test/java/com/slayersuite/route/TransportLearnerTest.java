package com.slayersuite.route;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** What the learner takes for a way somewhere: an object you stood at, with an option that can carry you. */
public class TransportLearnerTest
{
	@Test
	public void bankingAndSkillingOptionsNeverCarryYou()
	{
		assertTrue(TransportLearner.mayCarry("Climb-down"));
		assertTrue(TransportLearner.mayCarry("Enter"));
		assertTrue(TransportLearner.mayCarry("Squeeze-through"));
		assertTrue(TransportLearner.mayCarry("Board"));
		assertFalse(TransportLearner.mayCarry("Bank"));
		assertFalse(TransportLearner.mayCarry("Collect"));
		assertFalse(TransportLearner.mayCarry("Search"));
		assertFalse(TransportLearner.mayCarry("Pray-at"));
		assertFalse(TransportLearner.mayCarry("Examine"));
		assertFalse(TransportLearner.mayCarry("Walk here"));
		assertFalse(TransportLearner.mayCarry(""));
		assertFalse(TransportLearner.mayCarry(null));
	}

	@Test
	public void theJumpMustStartAtTheObject()
	{
		int ladder = Packed.of(3417, 3536, 0);
		assertTrue(TransportLearner.beside(Packed.of(3417, 3535, 0), ladder));
		assertTrue("a big object is named by one corner", TransportLearner.beside(Packed.of(3421, 3540, 0), ladder));
		assertFalse("walked off and teleported from somewhere else", TransportLearner.beside(Packed.of(3440, 3536, 0), ladder));
		assertFalse("another floor", TransportLearner.beside(Packed.of(3417, 3535, 1), ladder));
		assertFalse("no object was clicked", TransportLearner.beside(Packed.of(3417, 3535, 0), Integer.MIN_VALUE));
	}
}
