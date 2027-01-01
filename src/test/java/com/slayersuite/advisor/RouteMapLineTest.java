package com.slayersuite.advisor;

import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The route's line on the world map: what is kept of it for a map of a given size, and what is left out. */
public class RouteMapLineTest
{
	/** The map: 100 to 500 across, 50 to 350 down. */
	private static final int[] BOX = {100, 50, 500, 350};

	private static int trace(Path2D.Float into, int... xy)
	{
		int n = xy.length / 2;
		int[] xs = new int[n];
		int[] ys = new int[n];
		for (int i = 0; i < n; i++)
		{
			xs[i] = xy[2 * i];
			ys[i] = xy[2 * i + 1];
		}
		return RouteMapOverlay.trace(into, xs, ys, n, BOX[0], BOX[1], BOX[2], BOX[3]);
	}

	/** The path as words: M for a new start, L for a stretch, each with its point. */
	private static List<String> steps(Path2D.Float path)
	{
		List<String> out = new ArrayList<>();
		float[] c = new float[6];
		for (PathIterator it = path.getPathIterator(null); !it.isDone(); it.next())
		{
			int kind = it.currentSegment(c);
			out.add((kind == PathIterator.SEG_MOVETO ? "M" : kind == PathIterator.SEG_LINETO ? "L" : "?") + (int) c[0] + "," + (int) c[1]);
		}
		return out;
	}

	@Test
	public void aLineInsideTheMapIsOneUnbrokenLine()
	{
		Path2D.Float path = new Path2D.Float();
		assertEquals(3, trace(path, 120, 60, 130, 70, 140, 70, 150, 80));
		assertEquals("[M120,60, L130,70, L140,70, L150,80]", steps(path).toString());
	}

	@Test
	public void whatLiesOffOneSideIsLeftOutAndTheLineRunsToTheEdge()
	{
		Path2D.Float path = new Path2D.Float();
		// walks in from the left, crosses the map's left edge, walks on inside
		assertEquals(2, trace(path, 40, 100, 60, 100, 90, 100, 110, 100, 130, 100));
		// the stretch that crosses the edge is kept whole, from its point outside
		assertEquals("[M90,100, L110,100, L130,100]", steps(path).toString());
	}

	@Test
	public void aLineThatLeavesAndComesBackIsTwoLines()
	{
		Path2D.Float path = new Path2D.Float();
		// out over the top, along above the map, back in further right
		assertEquals(4, trace(path, 200, 70, 200, 55, 200, 40, 220, 30, 240, 30, 260, 40, 260, 60, 260, 80));
		assertEquals("[M200,70, L200,55, L200,40, M260,40, L260,60, L260,80]", steps(path).toString());
	}

	@Test
	public void aLongStretchAcrossTheMapIsKeptThoughBothEndsAreOutside()
	{
		Path2D.Float path = new Path2D.Float();
		// a ride from far left of the map to far right of it
		assertEquals(1, trace(path, 20, 200, 900, 210));
		assertEquals("[M20,200, L900,210]", steps(path).toString());
		// and one from the left of it to above it, which may clip the corner
		path.reset();
		assertEquals(1, trace(path, 20, 200, 300, 10));
	}

	@Test
	public void nothingIsKeptOfALineWhollyOffOneSide()
	{
		Path2D.Float path = new Path2D.Float();
		assertEquals(0, trace(path, 600, 60, 620, 80, 640, 500, 900, 900));
		assertTrue(steps(path).isEmpty());
		assertEquals(0, trace(path, 300, 300));
		assertEquals(0, trace(path));
		assertTrue(steps(path).isEmpty());
	}

	@Test
	public void theSidesOfTheBox()
	{
		assertEquals(0, RouteMapOverlay.side(100, 50, BOX[0], BOX[1], BOX[2], BOX[3]));
		assertEquals(0, RouteMapOverlay.side(500, 350, BOX[0], BOX[1], BOX[2], BOX[3]));
		assertEquals(1, RouteMapOverlay.side(99, 200, BOX[0], BOX[1], BOX[2], BOX[3]));
		assertEquals(2, RouteMapOverlay.side(501, 200, BOX[0], BOX[1], BOX[2], BOX[3]));
		assertEquals(4, RouteMapOverlay.side(300, 49, BOX[0], BOX[1], BOX[2], BOX[3]));
		assertEquals(8, RouteMapOverlay.side(300, 351, BOX[0], BOX[1], BOX[2], BOX[3]));
		assertEquals(5, RouteMapOverlay.side(0, 0, BOX[0], BOX[1], BOX[2], BOX[3]));
		assertEquals(10, RouteMapOverlay.side(900, 900, BOX[0], BOX[1], BOX[2], BOX[3]));
	}
}
