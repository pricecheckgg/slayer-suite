package com.slayersuite.advisor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The house line of the side panel: put together from the list, and read without touching the list. */
public class HouseSummaryTest
{
	private static HouseScanner.House house(long updated, String... facilities)
	{
		HouseScanner.House h = new HouseScanner.House();
		h.updated = updated;
		for (String f : facilities)
		{
			h.facilities.add(f);
		}
		return h;
	}

	@Test
	public void aHouseNeverLookedAtSaysSo()
	{
		assertTrue(HouseScanner.describe(house(0)).startsWith("Not scanned yet"));
		// what was seen does not count until the house has been saved once
		assertTrue(HouseScanner.describe(house(0, "fairy ring")).startsWith("Not scanned yet"));
	}

	@Test
	public void theFurnitureIsListedInOrderWithTheNexus()
	{
		HouseScanner.House h = house(5L, "spirit tree", "fairy ring", "ornate jewellery box");
		assertEquals("fairy ring, ornate jewellery box, spirit tree", HouseScanner.describe(h));
		h.nexus = true;
		assertEquals("fairy ring, ornate jewellery box, portal nexus, spirit tree", HouseScanner.describe(h));
		h.nexusXeric = true;
		h.nexusDigsite = true;
		assertEquals("fairy ring, ornate jewellery box, portal nexus (xeric) (digsite), spirit tree", HouseScanner.describe(h));
	}

	@Test
	public void aBareHouseIsScannedAndEmpty()
	{
		assertEquals("House scanned: no teleport furniture seen.", HouseScanner.describe(house(5L)));
	}

	@Test
	public void theLineIsThereBeforeAnyClient()
	{
		// the side panel asks on its own thread, before login and while the game adds to the list
		HouseScanner scanner = new HouseScanner(null, null, null);
		assertTrue(scanner.summary().startsWith("Not scanned yet"));
		assertEquals(scanner.summary(), HouseScanner.describe(scanner.getHouse()));
	}
}
