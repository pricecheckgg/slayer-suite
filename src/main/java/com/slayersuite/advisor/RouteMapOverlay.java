package com.slayersuite.advisor;

import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.route.Packed;
import com.slayersuite.route.Planner;
import com.slayersuite.route.RouteService;
import com.slayersuite.route.Router;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.Path2D;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.worldmap.WorldMap;
import net.runelite.api.worldmap.WorldMapData;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.worldmap.WorldMapOverlay;

/** The whole plan on the world map: a line along the route, and a ring where the teleport lands. */
public class RouteMapOverlay extends Overlay
{
	private static final Color SHADOW = new Color(0, 0, 0, 140);
	private static final Color LANDING = new Color(255, 215, 80, 230);
	private static final Stroke UNDER = new BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke OVER = new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	private static final Stroke RING = new BasicStroke(2f);
	/** A stretch this many pixels outside the map can still show the round end of its shadow inside it. */
	private static final int EDGE = 4;

	private final Client client;
	private final RouteService routes;
	private final SlayerSuiteConfig config;
	private final WorldMapOverlay worldMap;

	/**
	 * The line as last worked out, and everything it was worked out from. While none of that changes the same line is
	 * drawn again: placing a route's tiles on the map asks the client about every one of them.
	 */
	private final Path2D.Float line = new Path2D.Float();
	private Router.Route lineRoute;
	private int lineFrom;
	private final Rectangle lineBounds = new Rectangle();
	private float lineZoom;
	private int lineMapX;
	private int lineMapY;
	private WorldMapData lineSurface;
	private int[] xs = new int[256];
	private int[] ys = new int[256];

	@Inject
	public RouteMapOverlay(Client client, RouteService routes, SlayerSuiteConfig config, WorldMapOverlay worldMap)
	{
		this.client = client;
		this.routes = routes;
		this.config = config;
		this.worldMap = worldMap;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.MANUAL);
		drawAfterLayer(InterfaceID.Worldmap.MAP_CONTAINER);
		setPriority(PRIORITY_LOW);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (!config.routeWorldMap())
		{
			return null;
		}
		Widget map = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);
		Router.Route r = routes.current();
		if (map == null || map.isHidden() || r == null)
		{
			// nothing to draw: let go of the route the kept line was made from
			lineRoute = null;
			return null;
		}
		Rectangle bounds = map.getBounds();
		Shape clip = g.getClip();
		g.setClip(bounds);
		Color base = config.chevronColour().resolve(config.customChevronColour());
		int from = routes.onRoute() ? routes.from() : 0;
		Shape path = line(r, from, bounds);
		g.setStroke(UNDER);
		g.setColor(SHADOW);
		g.draw(path);
		g.setStroke(OVER);
		g.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), 220));
		g.draw(path);
		Planner.Plan plan = routes.plan();
		if (plan != null && plan.teleport != null && !routes.onRoute())
		{
			WorldPoint wp = Packed.toWorld(plan.teleport.tile);
			Point p = worldMap.mapWorldPointToGraphicsPoint(wp);
			if (p != null)
			{
				g.setStroke(RING);
				g.setColor(LANDING);
				g.drawOval(p.getX() - 6, p.getY() - 6, 12, 12);
				g.setFont(FontManager.getRunescapeSmallFont());
				String label = plan.teleport.label;
				g.setColor(SHADOW);
				g.drawString(label, p.getX() + 9, p.getY() + 5);
				g.setColor(LANDING);
				g.drawString(label, p.getX() + 8, p.getY() + 4);
			}
		}
		g.setClip(clip);
		return null;
	}

	/**
	 * The route from the given tile on as one line in the map's pixels, a corner at every second tile. Tiles that are
	 * not on the shown map are left out and the line runs on past them. Worked out again only when the route, your
	 * place on it, or the map's position, zoom, size or surface has changed.
	 */
	private Shape line(Router.Route r, int from, Rectangle bounds)
	{
		WorldMap view = client.getWorldMap();
		float zoom = view.getWorldMapZoom();
		Point at = view.getWorldMapPosition();
		WorldMapData surface = view.getWorldMapData();
		if (r == lineRoute && from == lineFrom && bounds.equals(lineBounds) && zoom == lineZoom
			&& at.getX() == lineMapX && at.getY() == lineMapY && surface == lineSurface)
		{
			return line;
		}
		int n = 0;
		int most = (r.tiles.size() - from + 1) / 2 + 1;
		if (most > xs.length)
		{
			xs = new int[most];
			ys = new int[most];
		}
		for (int i = from; i < r.tiles.size(); i += 2)
		{
			Point p = worldMap.mapWorldPointToGraphicsPoint(Packed.toWorld(r.tiles.get(i)));
			if (p != null)
			{
				xs[n] = p.getX();
				ys[n] = p.getY();
				n++;
			}
		}
		line.reset();
		trace(line, xs, ys, n, bounds.x - EDGE, bounds.y - EDGE, bounds.x + bounds.width + EDGE, bounds.y + bounds.height + EDGE);
		lineRoute = r;
		lineFrom = from;
		lineBounds.setBounds(bounds);
		lineZoom = zoom;
		lineMapX = at.getX();
		lineMapY = at.getY();
		lineSurface = surface;
		return line;
	}

	/**
	 * Adds the line through the first n points to the path. A stretch between two points is left out when both lie
	 * off the same side of the box, since none of it can show inside; every other stretch is kept whole, so a line
	 * that leaves the box still runs to its edge. Returns how many stretches were kept.
	 */
	static int trace(Path2D.Float into, int[] xs, int[] ys, int n, int minX, int minY, int maxX, int maxY)
	{
		int kept = 0;
		// true while the path's last point is the point before this one
		boolean joined = false;
		int before = 0;
		for (int i = 0; i < n; i++)
		{
			int side = side(xs[i], ys[i], minX, minY, maxX, maxY);
			if (i > 0)
			{
				if ((side & before) == 0)
				{
					if (!joined)
					{
						into.moveTo(xs[i - 1], ys[i - 1]);
					}
					into.lineTo(xs[i], ys[i]);
					joined = true;
					kept++;
				}
				else
				{
					joined = false;
				}
			}
			before = side;
		}
		return kept;
	}

	/** Which sides of the box the point lies off: 1 left, 2 right, 4 above, 8 below; 0 inside. */
	static int side(int x, int y, int minX, int minY, int maxX, int maxY)
	{
		return (x < minX ? 1 : x > maxX ? 2 : 0) | (y < minY ? 4 : y > maxY ? 8 : 0);
	}
}
