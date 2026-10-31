package com.slayersuite;

import com.slayersuite.card.TaskChoiceOption;
import com.slayersuite.card.TaskChoiceReader;
import com.slayersuite.card.TaskChoiceReader.Line;
import com.slayersuite.task.TaskModifier;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TaskChoiceReaderTest
{
	/** A stand-in for the dataset: three task names it knows. */
	private static final Function<String, String> KEYS = t ->
	{
		switch (t.toLowerCase())
		{
			case "wyrms": return "wyrms";
			case "bloodveld": return "bloodveld";
			case "dust devils": return "dustdevils";
			default: return null;
		}
	};

	private static Line line(int index, String text, int x, int y, int w, int h)
	{
		return new Line(index, text, new Rectangle(x, y, w, h));
	}

	/** Three rows under one another, each on its own background, texts in the order a script would make them. */
	private static List<Line> stackedLines()
	{
		return Arrays.asList(
			line(0, "Slayer Task Choice", 100, 10, 200, 20),
			line(2, "Wyrms", 110, 50, 60, 14),
			line(3, "Amount: 200 to 250", 110, 66, 120, 12),
			line(5, "+265% Superior unique chance", 300, 92, 150, 12),
			line(7, "Choose", 460, 60, 40, 12),
			line(9, "Bloodveld", 110, 130, 60, 14),
			line(10, "Amount: 150 to 200", 110, 146, 120, 12),
			line(12, "+40 Slayer Points", 300, 172, 150, 12),
			line(14, "Choose", 460, 140, 40, 12),
			line(16, "Dust devils", 110, 210, 60, 14),
			line(17, "Amount: 100 to 150", 110, 226, 120, 12),
			line(19, "-20 Assigned", 300, 252, 150, 12),
			line(21, "Choose", 460, 220, 40, 12));
	}

	private static List<Rectangle> stackedBoxes()
	{
		return Arrays.asList(
			new Rectangle(90, 0, 420, 300),   // the frame: holds every name, so it is nobody's row
			new Rectangle(100, 40, 400, 70),
			new Rectangle(455, 55, 50, 22),   // a button: holds no name
			new Rectangle(100, 120, 400, 70),
			new Rectangle(100, 200, 400, 70));
	}

	@Test
	public void readsStackedRowsFromTheirBackgrounds()
	{
		List<TaskChoiceOption> opts = TaskChoiceReader.read(stackedLines(), stackedBoxes(), KEYS);
		assertEquals(3, opts.size());
		TaskChoiceOption wyrms = opts.get(0);
		assertEquals("Wyrms", wyrms.getName());
		assertEquals("wyrms", wyrms.getKey());
		assertEquals(200, wyrms.getMin());
		assertEquals(250, wyrms.getMax());
		assertEquals(TaskModifier.Kind.SUPERIOR_CHANCE, wyrms.getModifier().getKind());
		assertEquals(265, wyrms.getModifier().getValue());
		// the row is its background, so the card can sit beside the whole row
		assertEquals(new Rectangle(100, 40, 400, 70), wyrms.getBounds());
		assertEquals(40, opts.get(1).getModifier().getValue());
		assertEquals("dustdevils", opts.get(2).getKey());
		assertEquals(-20, opts.get(2).getModifier().getValue());
		assertEquals(105, opts.get(2).expectedKills(), 1e-9);
		assertEquals(225, wyrms.expectedKills(), 1e-9);
	}

	@Test
	public void withoutBackgroundsARowRunsFromItsNameDownToTheNext()
	{
		// the superior pill sits at the bottom of the first row, nearer the second name than the first: the band rule still gives it to Wyrms
		List<TaskChoiceOption> opts = TaskChoiceReader.read(stackedLines(), Collections.emptyList(), KEYS);
		assertEquals(3, opts.size());
		assertEquals(TaskModifier.Kind.SUPERIOR_CHANCE, opts.get(0).getModifier().getKind());
		assertEquals(TaskModifier.Kind.POINTS, opts.get(1).getModifier().getKind());
		assertEquals(TaskModifier.Kind.QUANTITY, opts.get(2).getModifier().getKind());
		assertEquals(150, opts.get(1).getMin());
		// the row is then the union of its texts
		Rectangle b = opts.get(0).getBounds();
		assertEquals(110, b.x);
		assertEquals(50, b.y);
		assertTrue(b.contains(300, 92));
		// a pill a little above its name still belongs to it, and one above every name goes to the first
		List<Line> high = Arrays.asList(
			line(0, "+40 Slayer Points", 300, 40, 150, 12),
			line(1, "Wyrms", 110, 50, 60, 14),
			line(2, "+75% Slayer XP", 300, 122, 150, 12),
			line(3, "Bloodveld", 110, 130, 60, 14));
		List<TaskChoiceOption> two = TaskChoiceReader.read(high, null, KEYS);
		assertEquals(TaskModifier.Kind.POINTS, two.get(0).getModifier().getKind());
		assertEquals(TaskModifier.Kind.XP_BOOST, two.get(1).getModifier().getKind());
	}

	@Test
	public void columnsSideBySideReadLeftToRight()
	{
		List<Line> lines = Arrays.asList(
			line(1, "+40 Slayer Points", 320, 60, 100, 12),     // the pill above the name, in the second column
			line(2, "Bloodveld", 320, 80, 100, 14),
			line(3, "Amount: 150 to 200", 320, 100, 100, 12),
			line(4, "+75% Slayer XP", 100, 60, 100, 12),
			line(5, "Wyrms", 100, 80, 100, 14),
			line(6, "Amount: 200 to 250", 100, 100, 100, 12));
		List<TaskChoiceOption> opts = TaskChoiceReader.read(lines, null, KEYS);
		assertEquals(2, opts.size());
		assertEquals("Wyrms", opts.get(0).getName());
		assertEquals(TaskModifier.Kind.XP_BOOST, opts.get(0).getModifier().getKind());
		assertEquals(200, opts.get(0).getMin());
		assertEquals("Bloodveld", opts.get(1).getName());
		assertEquals(TaskModifier.Kind.POINTS, opts.get(1).getModifier().getKind());
	}

	@Test
	public void aRowWithoutAmountOrPillStillReads()
	{
		List<Line> lines = Arrays.asList(
			line(0, "Wyrms", 100, 50, 60, 14),
			line(1, "Bloodveld", 100, 130, 60, 14),
			line(2, "Amount: 150 to 200", 100, 146, 120, 12));
		List<TaskChoiceOption> opts = TaskChoiceReader.read(lines, null, KEYS);
		assertEquals(2, opts.size());
		assertFalse(opts.get(0).hasAmount());
		assertEquals(0, opts.get(0).expectedKills(), 0.0);
		assertFalse(opts.get(0).getModifier().present());
		assertEquals(TaskModifier.NONE, opts.get(0).bonus());
		assertEquals(175, opts.get(1).expectedKills(), 1e-9);
	}

	@Test
	public void nothingReadsWhenTheScreenIsNotWhatWeExpect()
	{
		assertTrue(TaskChoiceReader.read(new ArrayList<>(), null, KEYS).isEmpty());
		List<Line> junk = Arrays.asList(line(0, "Slayer Task Choice", 0, 0, 10, 10), line(1, "Amount: 200 to 250", 0, 20, 10, 10), line(2, "+40 Slayer Points", 0, 40, 10, 10));
		assertTrue(TaskChoiceReader.read(junk, null, KEYS).isEmpty());
		// more names than Mortimer offers
		List<Line> many = new ArrayList<>();
		for (int i = 0; i < 5; i++)
		{
			many.add(line(i, "Wyrms", 0, i * 30, 50, 12));
		}
		assertTrue(TaskChoiceReader.read(many, null, KEYS).isEmpty());
		// lines with no bounds are skipped, not crashed on
		List<Line> blind = Arrays.asList(new Line(0, "Wyrms", null), null, line(2, "Bloodveld", 0, 0, 50, 12));
		assertEquals(1, TaskChoiceReader.read(blind, null, KEYS).size());
	}

	@Test
	public void textIsCleanedBeforeItIsMatched()
	{
		assertEquals("Wyrms", TaskChoiceReader.clean("<col=ffffff>Wyrms</col>"));
		assertEquals("Amount: 200 to 250", TaskChoiceReader.clean("Amount:<br>200  to 250"));
		assertEquals("", TaskChoiceReader.clean(null));
		List<Line> lines = Arrays.asList(
			line(0, "<col=ff9040>Dust devils</col>", 100, 50, 60, 14),
			line(1, "Amount:<br>100 to 150", 100, 66, 120, 12),
			line(2, "<col=ff981f>+150% Clue chance</col>", 300, 60, 150, 12));
		List<TaskChoiceOption> opts = TaskChoiceReader.read(lines, null, KEYS);
		assertEquals(1, opts.size());
		assertEquals("Dust devils", opts.get(0).getName());
		assertEquals(100, opts.get(0).getMin());
		assertEquals(150, opts.get(0).getMax());
		assertEquals(TaskModifier.Kind.CLUES, opts.get(0).getModifier().getKind());
	}

	@Test
	public void amountsReadRangesAndSingles()
	{
		assertArrayEquals(new int[]{200, 250}, TaskChoiceReader.amount("Amount: 200 to 250"));
		assertArrayEquals(new int[]{200, 250}, TaskChoiceReader.amount("amount 200-250"));
		assertArrayEquals(new int[]{120, 120}, TaskChoiceReader.amount("Amount: 120"));
		assertArrayEquals(new int[]{1000, 1200}, TaskChoiceReader.amount("Amount: 1,000 to 1,200"));
		assertNull(TaskChoiceReader.amount("Wyrms"));
		assertNull(TaskChoiceReader.amount("Amount: lots"));
	}
}
