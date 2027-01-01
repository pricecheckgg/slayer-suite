package com.slayersuite.card;

import java.util.TreeSet;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The pulsing heading and the fading cards are drawn at a handful of sizes, never at a size of their own for each frame. */
public class FadeStepsTest
{
	private static float ease(float k)
	{
		return 1f - (1f - k) * (1f - k);
	}

	@Test
	public void theSuperiorHeadingPulsesThroughFiveSizes()
	{
		TreeSet<Float> sizes = new TreeSet<>();
		for (long now = 0; now < 5000; now++)
		{
			float pulse = 0.6f + 0.4f * (float) Math.abs(Math.sin(now / 160.0));
			float size = SuperiorOverlay.pulseSize(SuperiorOverlay.pulseStep(pulse));
			sizes.add(size);
			// never further from the size the pulse asks for than half a step
			assertEquals(18f + 2f * pulse, size, 0.1001f);
		}
		assertEquals(5, sizes.size());
		assertEquals(19.2f, sizes.first(), 0.0001f);
		assertEquals(20f, sizes.last(), 0.0001f);
	}

	@Test
	public void aPulseOutsideItsRangeStaysOnTheEndSizes()
	{
		assertEquals(0, SuperiorOverlay.pulseStep(0f));
		assertEquals(0, SuperiorOverlay.pulseStep(0.6f));
		assertEquals(4, SuperiorOverlay.pulseStep(1f));
		assertEquals(4, SuperiorOverlay.pulseStep(3f));
	}

	@Test
	public void theCardFadesInThroughSixSizesAndRestsAtItsOwn()
	{
		TreeSet<Float> scales = new TreeSet<>();
		for (int t = 0; t < 350; t++)
		{
			float scale = 1.25f - 0.25f * ease(t / 350f);
			float drawn = TaskCompleteOverlay.stepValue(TaskCompleteOverlay.step(scale, 1f, 1.25f, 6), 1f, 1.25f, 6);
			scales.add(drawn);
			assertEquals(scale, drawn, 0.0251f);
		}
		assertEquals(6, scales.size());
		assertEquals(1.25f, scales.last(), 0.0001f);
		// at rest the card is drawn at exactly its own sizes
		assertEquals(0, TaskCompleteOverlay.step(1f, 1f, 1.25f, 6));
		assertTrue(TaskCompleteOverlay.stepValue(0, 1f, 1.25f, 6) == 1f);
	}

	@Test
	public void theLastKillsDigitShrinksThroughSevenSizes()
	{
		TreeSet<Float> scales = new TreeSet<>();
		for (int t = 0; t <= 900; t++)
		{
			float k = t / 900f;
			float scale = 1.6f - 0.6f * ease(Math.min(1f, k * 3));
			float drawn = TaskCompleteOverlay.stepValue(TaskCompleteOverlay.step(scale, 1f, 1.6f, 7), 1f, 1.6f, 7);
			scales.add(drawn);
			assertEquals(scale, drawn, 0.0501f);
		}
		assertEquals(7, scales.size());
		assertEquals(1.6f, scales.last(), 0.0001f);
		assertTrue(scales.first() == 1f);
	}

	@Test
	public void theCountersPopThroughFiveSizes()
	{
		TreeSet<Float> pops = new TreeSet<>();
		for (int since = 0; since < 260; since++)
		{
			float pop = 1f + 0.22f * (1f - since / 260f);
			pops.add(TaskCompleteOverlay.stepValue(TaskCompleteOverlay.step(pop, 1f, 1.22f, 5), 1f, 1.22f, 5));
		}
		assertEquals(5, pops.size());
		assertEquals(1.22f, pops.last(), 0.0001f);
		// no pop at all is the resting font, not a sixth one
		assertEquals(0, TaskCompleteOverlay.step(1f, 1f, 1.22f, 5));
	}

	@Test
	public void aValueOutsideItsRangeStaysOnTheEndSteps()
	{
		assertEquals(5, TaskCompleteOverlay.step(9f, 1f, 1.25f, 6));
		assertEquals(0, TaskCompleteOverlay.step(0.2f, 1f, 1.25f, 6));
		assertEquals(0, TaskCompleteOverlay.step(Float.NaN, 1f, 1.25f, 6));
	}
}
