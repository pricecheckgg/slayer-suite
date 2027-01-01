package com.slayersuite.advisor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

/** The minimap arrow measures the way to the spot as the advisor does: a dungeon counts as the ground above it. */
public class GpsFoldTest
{
	@Test
	public void aCaveUnderYourFeetIsNotSixThousandTilesNorth()
	{
		// at the Kourend statue, with the Catacombs' dust devils pinned
		int east = 1713 - 1643;
		int north = GpsOverlay.north(3673, 10019);
		assertEquals(-54, north);
		assertEquals(88, Math.round(Math.hypot(east, north)));
		assertEquals("SE", Advisor.compass(east, north));
	}

	@Test
	public void fromBelowToTheSurfaceFoldsTheSameWay()
	{
		// in the Catacombs, with a spot on the surface pinned
		assertEquals(54, GpsOverlay.north(10019, 3673));
		assertEquals("N", Advisor.compass(0, GpsOverlay.north(10019, 3673)));
	}

	@Test
	public void onOneLevelNothingIsFolded()
	{
		assertEquals(120, GpsOverlay.north(3200, 3320));
		assertEquals(-40, GpsOverlay.north(9800, 9760));
		assertEquals(0, GpsOverlay.north(6399, 6399));
	}

	@Test
	public void theArrowAndTheCardAgree()
	{
		// the same numbers the advisor's own distance is made of
		int fromY = 3673;
		int toY = 10019;
		assertEquals(Advisor.surfaceY(toY) - Advisor.surfaceY(fromY), GpsOverlay.north(fromY, toY));
	}
}
