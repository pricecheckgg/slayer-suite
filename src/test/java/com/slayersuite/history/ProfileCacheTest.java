package com.slayersuite.history;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ProfileCacheTest
{
	@Test
	public void aValueIsKeptForItsProfileOnly()
	{
		ProfileCache<String> cache = new ProfileCache<>();
		assertNull(cache.get("a"));
		cache.put("a", "of a", cache.version());
		assertEquals("of a", cache.get("a"));
		assertNull("never another account's", cache.get("b"));
		assertNull(cache.get(null));

		cache.put("b", "of b", cache.version());
		assertEquals("of b", cache.get("b"));
		assertNull(cache.get("a"));
	}

	@Test
	public void clearingDropsTheValue()
	{
		ProfileCache<String> cache = new ProfileCache<>();
		cache.put("a", "old", cache.version());
		cache.clear();
		assertNull(cache.get("a"));
	}

	@Test
	public void aValueReadBeforeAClearIsNotKept()
	{
		// the Swing thread starts reading, the client thread saves and clears, the Swing thread finishes
		ProfileCache<String> cache = new ProfileCache<>();
		int before = cache.version();
		cache.clear();
		cache.put("a", "read before the save", before);
		assertNull(cache.get("a"));

		cache.put("a", "read after the save", cache.version());
		assertEquals("read after the save", cache.get("a"));
	}
}
