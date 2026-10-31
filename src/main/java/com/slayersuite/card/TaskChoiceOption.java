package com.slayersuite.card;

import com.slayersuite.task.TaskModifier;
import java.awt.Rectangle;
import lombok.Value;

/**
 * One task on Mortimer's choice screen as it was read: the name, the amount range, the bonus
 * pill and where its row sits on the canvas.
 */
@Value
public class TaskChoiceOption
{
	/** The name as the screen shows it. */
	String name;
	/** The dataset key the name resolved to. */
	String key;
	/** The amount range as shown; both 0 when no amount line was found. */
	int min;
	int max;
	/** The bonus pill; NONE when no pill was read. */
	TaskModifier modifier;
	/** The option's row on the canvas: its background when one was found, else the union of its texts. */
	Rectangle bounds;

	public boolean hasAmount()
	{
		return max > 0;
	}

	/** The middle of the range shown. */
	public double midAmount()
	{
		return hasAmount() ? (min + max) / 2.0 : 0;
	}

	/** Kills to expect: the middle of the range plus the Assigned bonus, which the screen shows beside the range rather than inside it. */
	public double expectedKills()
	{
		if (!hasAmount())
		{
			return 0;
		}
		double n = midAmount();
		if (modifier != null && modifier.getKind() == TaskModifier.Kind.QUANTITY)
		{
			n += modifier.getValue();
		}
		return Math.max(0, n);
	}

	/** The bonus, never null. */
	public TaskModifier bonus()
	{
		return modifier == null ? TaskModifier.NONE : modifier;
	}
}
