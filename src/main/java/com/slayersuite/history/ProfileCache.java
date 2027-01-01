package com.slayersuite.history;

/**
 * One value read for one RuneScape profile, kept until it is cleared or another profile's is kept.
 * Safe from any thread; the client thread and the Swing thread both ask.
 */
final class ProfileCache<T>
{
	private static final class Entry<T>
	{
		final String profile;
		final T value;

		Entry(String profile, T value)
		{
			this.profile = profile;
			this.value = value;
		}
	}

	private volatile Entry<T> entry;
	private int version;

	/** The value kept for this profile, or null when there is none. */
	T get(String profile)
	{
		Entry<T> e = entry;
		return e != null && e.profile.equals(profile) ? e.value : null;
	}

	/** Taken before the source is read, and handed to put together with what was read. */
	synchronized int version()
	{
		return version;
	}

	/** Keeps a value, unless the cache was cleared since that version: what was read may be from before the change. */
	synchronized void put(String profile, T value, int version)
	{
		if (version == this.version)
		{
			entry = new Entry<>(profile, value);
		}
	}

	/** The source changed. Nothing is kept, and nothing that is being read at this moment will be. */
	synchronized void clear()
	{
		version++;
		entry = null;
	}
}
