package com.slayersuite.advisor;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** A spot you picked with Go stays pinned; a pin the plugin set, or one your feet took, still follows you. */
public class PinChoiceTest
{
	@Test
	public void aPinYouPickedWithGoStays()
	{
		// standing at one spot's door with another spot pinned by hand: the pin is not moved back
		boolean byHand = Advisor.pickedByHand(true, false, false);
		assertTrue(byHand);
		assertFalse(Advisor.followsYou(byHand, false, false));
	}

	@Test
	public void thePluginsOwnPinFollowsYouToAnotherSpot()
	{
		// the plugin sets its pin by the same call and marks it as its own right after
		boolean byHand = Advisor.pickedByHand(true, true, false);
		assertFalse(byHand);
		assertTrue(Advisor.followsYou(byHand, false, false));
	}

	@Test
	public void aPinYourFeetTookFollowsYouOn()
	{
		// you walked into a spot and it took the pin: walking on to another spot's door moves it again
		boolean byHand = Advisor.pickedByHand(false, false, false);
		assertFalse(byHand);
		assertTrue(Advisor.followsYou(byHand, false, false));
	}

	@Test
	public void theLoopGuidesBankOrMasterIsNotYourPick()
	{
		assertFalse(Advisor.pickedByHand(true, false, true));
	}

	@Test
	public void nothingMovesOnceYouAreThereOrOnTheWayToABank()
	{
		assertFalse(Advisor.followsYou(false, true, false));
		assertFalse(Advisor.followsYou(false, false, true));
		assertFalse(Advisor.followsYou(true, true, true));
	}
}
