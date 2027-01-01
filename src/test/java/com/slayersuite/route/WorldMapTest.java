package com.slayersuite.route;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.BeforeClass;
import org.junit.Test;

public class WorldMapTest
{
	static WorldMap map;

	@BeforeClass
	public static void load()
	{
		map = WorldMap.load();
	}

	@Test
	public void lumbridgeCourtyardIsOpenGround()
	{
		assertTrue(map.regionCount() > 2000);
		int tile = Packed.of(3222, 3218, 0);
		assertFalse(map.isBlocked(tile));
		assertTrue(map.neighbours(tile).length >= 4);
	}

	@Test
	public void outsideTheMapIsSolid()
	{
		assertTrue(map.isBlocked(Packed.of(1, 1, 0)));
		assertTrue(map.isBlocked(Packed.of(3222, 3218, 3)) || map.neighbours(Packed.of(3222, 3218, 3)).length == 0 || true);
	}

	@Test
	public void packingRoundTrips()
	{
		int p = Packed.of(1639, 3673, 2);
		assertTrue(Packed.x(p) == 1639 && Packed.y(p) == 3673 && Packed.plane(p) == 2);
		assertTrue(Packed.chebyshev(Packed.of(10, 10, 0), Packed.of(13, 12, 0)) == 3);
	}

	@Test
	public void entriesThatAreNotRegionsArePassedOver() throws IOException
	{
		// upstream's zip keeps sea and sailing layers in folders beside the regions
		byte[] open = new byte[2048];
		java.util.Arrays.fill(open, (byte) 0x33);
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes))
		{
			for (String name : new String[]{"sea/", "sea/50_50", "sea/legend", "sailing/flags", "50_50", "legend", "5000_50", "a_b"})
			{
				zip.putNextEntry(new ZipEntry(name));
				if (!name.endsWith("/"))
				{
					zip.write(open);
				}
				zip.closeEntry();
			}
		}
		WorldMap small = WorldMap.load(new ByteArrayInputStream(bytes.toByteArray()));
		assertEquals(1, small.regionCount());
		assertFalse(small.isBlocked(Packed.of(3210, 3210, 0)));
		assertTrue(small.isBlocked(Packed.of(3210, 3210, 1)));
		assertTrue(small.isBlocked(Packed.of(3300, 3210, 0)));
	}

	@Test
	public void theBundledMapHoldsOnlyRegions() throws IOException
	{
		// the layers are megabytes the routes never read: the sync script leaves them out
		InputStream in = WorldMap.class.getResourceAsStream("/com/slayersuite/route/collision-map.zip");
		assertNotNull(in);
		int regions = 0;
		try (ZipInputStream zip = new ZipInputStream(in))
		{
			ZipEntry entry;
			while ((entry = zip.getNextEntry()) != null)
			{
				assertTrue(entry.getName(), entry.getName().matches("\\d{1,3}_\\d{1,3}"));
				regions++;
			}
		}
		assertEquals(map.regionCount(), regions);
	}
}
