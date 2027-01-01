package com.slayersuite.advisor;

import com.slayersuite.data.LocationRecord;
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

	private static LocationRecord spot(String name)
	{
		LocationRecord l = new LocationRecord();
		l.setName(name);
		return l;
	}

	@Test
	public void theSpotYouStandInTakesThePin()
	{
		LocationRecord tower = spot("Slayer Tower");
		LocationRecord catacombs = spot("Catacombs of Kourend");
		// nothing pinned, or the plugin's own pin elsewhere: you are here, so this is the spot
		assertTrue(Advisor.claimsPin(tower, null, false, null));
		assertTrue(Advisor.claimsPin(tower, catacombs, false, null));
		// it has the pin already
		assertFalse(Advisor.claimsPin(tower, tower, false, null));
		assertFalse(Advisor.claimsPin(null, catacombs, false, null));
	}

	@Test
	public void goPressedInsideASpotIsNotUndoneByThatSpot()
	{
		LocationRecord tower = spot("Slayer Tower");
		LocationRecord catacombs = spot("Catacombs of Kourend");
		// slaying in the tower, Go pressed on the Catacombs: the tower does not take the pin back
		assertFalse(Advisor.claimsPin(tower, catacombs, true, tower));
		// the same spot read from the dataset again is still the same spot
		assertFalse(Advisor.claimsPin(spot("Slayer Tower"), catacombs, true, tower));
	}

	@Test
	public void aSpotYouWalkIntoLaterStillTakesAPinYouPicked()
	{
		LocationRecord tower = spot("Slayer Tower");
		LocationRecord catacombs = spot("Catacombs of Kourend");
		LocationRecord stronghold = spot("Stronghold Slayer Cave");
		// Go pressed outside any spot, then you walk into the tower
		assertTrue(Advisor.claimsPin(tower, catacombs, true, null));
		// Go pressed in the stronghold, and you arrive at the tower on the way
		assertTrue(Advisor.claimsPin(tower, catacombs, true, stronghold));
	}

	@Test
	public void thePluginsOwnPinIsGivenUpToTheSpotYouStandIn()
	{
		LocationRecord tower = spot("Slayer Tower");
		LocationRecord catacombs = spot("Catacombs of Kourend");
		// a new task arrives while you stand in one of its spots and the plugin pins another: you are here already
		assertTrue(Advisor.claimsPin(tower, catacombs, false, tower));
	}

	@Test
	public void nothingMovesOnceYouAreThereOrOnTheWayToABank()
	{
		assertFalse(Advisor.followsYou(false, true, false));
		assertFalse(Advisor.followsYou(false, false, true));
		assertFalse(Advisor.followsYou(true, true, true));
	}
}
