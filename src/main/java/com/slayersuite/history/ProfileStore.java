package com.slayersuite.history;

import java.util.List;

/**
 * Where the per-account values are kept. Every call names the RuneScape profile, so a value that was
 * read for one account can go back to that account and to no other, whoever is logged in by then.
 */
interface ProfileStore
{
	/** The profile in use now; null before the first login and while a new account has none yet. */
	String profile();

	/** A stored value, or null when there is none or the profile is null. */
	String get(String profile, String key);

	/** Stores a value. Does nothing for a null profile. */
	void set(String profile, String key, String value);

	/** The keys stored for a profile that start with a prefix, as the client lists them. */
	List<String> keys(String profile, String prefix);
}
