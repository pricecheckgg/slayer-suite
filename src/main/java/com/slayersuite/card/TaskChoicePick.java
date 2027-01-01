package com.slayersuite.card;

/** How the task choice helper picks among the tasks Mortimer offers. */
public enum TaskChoicePick
{
	QUICKEST_UNTIL_UNLOCK("Quickest until 50 tasks"),
	ALWAYS_QUICKEST("Always the quickest"),
	BEST_RATES("Best rates");

	private final String label;

	TaskChoicePick(String label)
	{
		this.label = label;
	}

	@Override
	public String toString()
	{
		return label;
	}
}
