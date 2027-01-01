package com.slayersuite.history;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** A store in memory: each profile's values in a map, and the profile in use set the way the client changes it. */
final class FakeStore implements ProfileStore
{
	static final String A = "rsprofile.aaaaaaaa";
	static final String B = "rsprofile.bbbbbbbb";

	String profile;
	final Map<String, Map<String, String>> values = new HashMap<>();
	/** Every write as "profile key", oldest first. */
	final List<String> writes = new ArrayList<>();
	int reads;
	int listings;
	/** When set, every write made while the calling thread holds this object's lock is counted. */
	Object lock;
	int writesUnderLock;

	@Override
	public String profile()
	{
		return profile;
	}

	@Override
	public String get(String profile, String key)
	{
		reads++;
		Map<String, String> of = profile == null ? null : values.get(profile);
		return of == null ? null : of.get(key);
	}

	@Override
	public void set(String profile, String key, String value)
	{
		if (profile == null)
		{
			return;
		}
		writes.add(profile + " " + key);
		if (lock != null && Thread.holdsLock(lock))
		{
			writesUnderLock++;
		}
		put(profile, key, value);
	}

	@Override
	public List<String> keys(String profile, String prefix)
	{
		listings++;
		List<String> out = new ArrayList<>();
		Map<String, String> of = profile == null ? null : values.get(profile);
		if (of != null)
		{
			for (String key : of.keySet())
			{
				if (key.startsWith(prefix))
				{
					out.add(key);
				}
			}
		}
		return out;
	}

	/** Puts a value in place without counting it as a write by the history. */
	void put(String profile, String key, String value)
	{
		values.computeIfAbsent(profile, p -> new TreeMap<>()).put(key, value);
	}

	String value(String profile, String key)
	{
		Map<String, String> of = values.get(profile);
		return of == null ? null : of.get(key);
	}
}
