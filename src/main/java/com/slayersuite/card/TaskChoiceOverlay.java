package com.slayersuite.card;

import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.advisor.Advisor;
import com.slayersuite.advisor.ScoredLocation;
import com.slayersuite.card.TaskChoiceReader.Line;
import com.slayersuite.data.ItemGroups;
import com.slayersuite.data.ItemRule;
import com.slayersuite.data.MonsterRecord;
import com.slayersuite.data.SlayerDataset;
import com.slayersuite.data.TaskRecord;
import com.slayersuite.history.TaskHistory;
import com.slayersuite.history.TaskStats;
import com.slayersuite.readiness.ReadinessChecker;
import com.slayersuite.task.TaskModifier;
import com.slayersuite.trip.TripMath;
import com.slayersuite.ui.Palette;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.BackgroundComponent;

/**
 * Beside each task on Mortimer's choice screen: your kills, xp and gp per hour on it, the time its
 * amount takes at your rate, what its bonus is worth, the items you lack and the best spot, with
 * BEST on the one the numbers favour, or QUICKEST on the one that takes the least time when the
 * pick setting goes by time. Reads the screen's texts; never clicks anything, and draws nothing
 * when the screen does not read as expected.
 */
@Slf4j
public class TaskChoiceOverlay extends Overlay
{
	/** The elite Combat Achievements tier (RuneLite's Varbits names 12866 COMBAT_ACHIEVEMENT_TIER_ELITE) makes superiors one in 150. */
	static final int ELITE_TIER_VARBIT = 12866;
	private static final Color OK = Palette.OK;
	private static final Color MISSING = Palette.BAD;
	private static final Color WARN = Palette.WARN;
	private static final Color DIM = Palette.DIM;
	private static final int CARD_W = 236;
	private static final int PAD = 6;
	private static final int GAP = 8;
	/** The least room between two cards. */
	private static final int CARD_GAP = 4;
	private static final int MAX_DEPTH = 8;

	/** One option worked through, ready to draw. */
	private static final class Card
	{
		TaskChoiceOption option;
		TaskChoiceMath.Take take;
		String verdict = "";
		/** The verdict is the top one, BEST or QUICKEST. */
		boolean pick;
		String rates;
		boolean ratesOwn;
		String amount;
		/** Why the quick task is the pick; on the pick alone, and only while the third choice is still ahead. */
		String why;
		List<String> bonus = new ArrayList<>();
		String lack;
		String spot;
		Color spotColour = Color.WHITE;
	}

	private final Client client;
	private final SlayerDataset dataset;
	private final TaskHistory history;
	private final Advisor advisor;
	private final ReadinessChecker readiness;
	private final SlayerSuiteConfig config;

	private final Font std = FontManager.getRunescapeFont();
	private final Font small = FontManager.getRunescapeSmallFont();
	private final Font bold = FontManager.getRunescapeBoldFont();

	private boolean open;
	private volatile List<Card> cards = Collections.emptyList();
	private volatile Rectangle frame;
	private int rescanTick;
	/** The pick setting the cards were last built with, so a change shows on the next tick. */
	private TaskChoicePick builtWith;
	private boolean told;
	/** What the last scan saw, for the ::ss choice report. */
	private List<Line> lastLines = Collections.emptyList();
	private List<Rectangle> lastBoxes = Collections.emptyList();

	@Inject
	public TaskChoiceOverlay(Client client, SlayerDataset dataset, TaskHistory history, Advisor advisor, ReadinessChecker readiness, SlayerSuiteConfig config)
	{
		this.client = client;
		this.dataset = dataset;
		this.history = history;
		this.advisor = advisor;
		this.readiness = readiness;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setPriority(PRIORITY_HIGH);
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded e)
	{
		if (e.getGroupId() == InterfaceID.SLAYER_TASK_CHOICE)
		{
			open = true;
			cards = Collections.emptyList();
			rescanTick = 0;
			told = false;
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed e)
	{
		if (e.getGroupId() == InterfaceID.SLAYER_TASK_CHOICE)
		{
			open = false;
			cards = Collections.emptyList();
		}
	}

	@Subscribe
	public void onGameTick(GameTick t)
	{
		if (!open || !config.taskChoiceOverlay())
		{
			return;
		}
		// the texts arrive a tick or two after the interface loads: scan every tick until they read, then now and then
		if (cards.isEmpty() || rescanTick++ % 10 == 0 || config.taskChoicePick() != builtWith)
		{
			scan();
		}
	}

	// ---------------------------------------------------------------- reading the screen

	private void scan()
	{
		Widget content = client.getWidget(InterfaceID.SlayerTaskChoice.CONTENT);
		Widget root = content != null && !content.isHidden() ? content : client.getWidget(InterfaceID.SlayerTaskChoice.UNIVERSE);
		if (root == null)
		{
			quiet("the task choice screen has no CONTENT or UNIVERSE widget");
			cards = Collections.emptyList();
			return;
		}
		List<Line> lines = new ArrayList<>();
		List<Rectangle> boxes = new ArrayList<>();
		collect(root, lines, boxes, 0);
		lastLines = lines;
		lastBoxes = boxes;
		List<TaskChoiceOption> options = TaskChoiceReader.read(lines, boxes, text ->
		{
			TaskRecord r = dataset.find(text);
			return r == null ? null : r.getKey();
		});
		if (options.isEmpty())
		{
			if (!lines.isEmpty())
			{
				quiet("no task read from " + lines.size() + " texts under " + (root == content ? "CONTENT" : "UNIVERSE") + ": " + describe(lines));
			}
			cards = Collections.emptyList();
			return;
		}
		Widget f = client.getWidget(InterfaceID.SlayerTaskChoice.FRAME);
		frame = f != null && !f.isHidden() ? f.getBounds() : root.getBounds();

		boolean unlocked = varbit(VarbitID.SLAYER_UNLOCK_SUPERIORMOBS) > 0;
		boolean elite = varbit(ELITE_TIER_VARBIT) >= 1;
		List<Card> built = new ArrayList<>();
		List<TaskChoiceMath.Take> takes = new ArrayList<>();
		for (TaskChoiceOption o : options)
		{
			Card c = new Card();
			c.option = o;
			TaskRecord rec = dataset.byKey(o.getKey());
			TaskStats stats = history.statsFor(o.getKey());
			MonsterRecord m = rec == null ? null : rec.primaryMonster();
			double wikiXp = m != null && m.getSlayerXp() != null ? m.getSlayerXp() : 0;
			TaskChoiceMath.Rates rates;
			if (stats != null && stats.hasRate())
			{
				rates = new TaskChoiceMath.Rates(true, stats.killsPerHour(), stats.xpPerKill() > 0 ? stats.xpPerKill() : wikiXp, stats.gpPerKill(), stats.getTasksFinished());
				c.rates = Math.round(stats.killsPerHour()) + "/h, " + TripMath.formatK(Math.round(stats.xpPerHour())) + " xp/h, "
					+ TripMath.formatK(Math.round(stats.gpPerHour())) + " gp/h" + (stats.getTasksFinished() > 0 ? ", " + stats.getTasksFinished() + " done" : "");
				c.ratesOwn = true;
			}
			else
			{
				rates = TaskChoiceMath.Rates.wiki(wikiXp);
				c.rates = "No history yet" + (wikiXp > 0 ? ", wiki " + fmt(wikiXp) + " xp a kill" : "");
			}
			int req = rec != null && rec.getSlayerLevel() != null ? rec.getSlayerLevel() : 1;
			boolean hasSuperior = rec != null && rec.getSuperiors() != null && !rec.getSuperiors().isEmpty();
			c.take = TaskChoiceMath.take(o, rates, req, hasSuperior, unlocked, elite);
			takes.add(c.take);
			if (!o.hasAmount())
			{
				c.amount = "Amount not read";
			}
			else if (c.take.isEstimated())
			{
				c.amount = "About " + Math.round(c.take.getKills()) + " kills, time unknown";
			}
			else
			{
				c.amount = "About " + Math.round(c.take.getKills()) + " kills, " + TaskChoiceMath.time(c.take.getHours()) + " at your rate";
			}
			c.bonus = TaskChoiceMath.bonusLines(c.take);
			if (rec != null)
			{
				c.lack = lacking(rec);
				ScoredLocation spot = bestSpot(rec);
				if (spot != null)
				{
					String flags = spot.getReasons().isEmpty() ? "" : " (" + String.join(", ", spot.getReasons()) + ")";
					c.spot = "Spot: " + spot.getLocation().getName() + flags;
					c.spotColour = spot.isLocked() ? MISSING : spot.isWilderness() ? WARN : Color.WHITE;
				}
			}
			built.add(c);
		}
		TaskChoicePick pick = config.taskChoicePick();
		int toGo = TaskChoiceMath.tasksToThirdChoice(finishedWithMortimer(), built.size());
		List<String> verdicts = TaskChoiceMath.verdicts(takes, TaskChoiceMath.byTime(pick, toGo));
		for (int i = 0; i < built.size(); i++)
		{
			Card c = built.get(i);
			c.verdict = verdicts.get(i);
			c.pick = TaskChoiceMath.isPick(c.verdict);
			c.why = c.pick ? TaskChoiceMath.unlockLine(pick, toGo) : null;
		}
		builtWith = pick;
		cards = built;
		if (!told)
		{
			told = true;
			log.debug("Slayer Suite: task choice read {} options from {} texts and {} boxes under {}: {}", built.size(), lines.size(), boxes.size(),
				root == content ? "CONTENT" : "UNIVERSE", summary());
		}
	}

	/** Every visible text under the widget as a line, every other visible thing with a size as a box. */
	private static void collect(Widget w, List<Line> lines, List<Rectangle> boxes, int depth)
	{
		if (w == null || depth > MAX_DEPTH || w.isHidden())
		{
			return;
		}
		Rectangle b = w.getBounds();
		String t = w.getText();
		if (t != null && !TaskChoiceReader.clean(t).isEmpty())
		{
			lines.add(new Line(w.getIndex(), t, b));
		}
		else if (b != null && b.width > 0 && b.height > 0)
		{
			boxes.add(b);
		}
		for (Widget[] group : new Widget[][]{w.getStaticChildren(), w.getDynamicChildren(), w.getNestedChildren()})
		{
			if (group == null)
			{
				continue;
			}
			for (Widget c : group)
			{
				collect(c, lines, boxes, depth + 1);
			}
		}
	}

	private int varbit(int id)
	{
		try
		{
			return client.getVarbitValue(id);
		}
		catch (RuntimeException e)
		{
			return 0;
		}
	}

	/** Tasks finished with Mortimer as the game counts them; 0 when the value cannot be read. */
	private int gameCount()
	{
		try
		{
			return client.getVarpValue(VarPlayerID.SLAYER_MORTIMER_TASKS_COMPLETED);
		}
		catch (RuntimeException e)
		{
			return 0;
		}
	}

	/**
	 * Tasks finished with Mortimer: the game's own count, or the one history last read from chat
	 * when that is higher. The count only grows, so the higher reading is the newer one.
	 */
	private int finishedWithMortimer()
	{
		return Math.max(gameCount(), history.mortimerTasks());
	}

	/** Said once per opening of the screen, at debug. */
	private void quiet(String why)
	{
		if (!told)
		{
			told = true;
			log.debug("Slayer Suite: task choice helper drew nothing: {}", why);
		}
	}

	private static String describe(List<Line> lines)
	{
		StringBuilder sb = new StringBuilder();
		for (Line l : lines)
		{
			if (sb.length() > 0)
			{
				sb.append(" | ");
			}
			sb.append(l.getIndex()).append(':').append(TaskChoiceReader.clean(l.getText()));
			if (l.getBounds() != null)
			{
				sb.append('@').append(l.getBounds().x).append(',').append(l.getBounds().y).append(' ').append(l.getBounds().width).append('x').append(l.getBounds().height);
			}
		}
		return sb.toString();
	}

	/** "Wyrms 200-250 +265% Superior unique chance (BEST), ..." for chat. */
	public String summary()
	{
		List<Card> cs = cards;
		if (cs.isEmpty())
		{
			return open ? "nothing read from the task choice screen yet" : "the task choice screen is not open";
		}
		StringBuilder sb = new StringBuilder();
		for (Card c : cs)
		{
			if (sb.length() > 0)
			{
				sb.append("; ");
			}
			TaskChoiceOption o = c.option;
			sb.append(o.getName());
			if (o.hasAmount())
			{
				sb.append(' ').append(o.getMin()).append('-').append(o.getMax());
			}
			if (o.bonus().present())
			{
				sb.append(' ').append(o.bonus().label());
			}
			if (!c.verdict.isEmpty())
			{
				sb.append(" (").append(c.verdict).append(')');
			}
		}
		return sb.toString();
	}

	/** Logs everything the last scan saw (each text with its index and bounds, each box) at info, and returns the summary. For ::ss choice. */
	public String report()
	{
		log.info("Slayer Suite: task choice screen texts: {}", describe(lastLines));
		StringBuilder sb = new StringBuilder();
		for (Rectangle b : lastBoxes)
		{
			if (sb.length() > 0)
			{
				sb.append(" | ");
			}
			sb.append(b.x).append(',').append(b.y).append(' ').append(b.width).append('x').append(b.height);
		}
		log.info("Slayer Suite: task choice screen boxes: {}", sb);
		log.info("Slayer Suite: task choice superiors unlocked {}, elite tier varbit {}, read: {}", varbit(VarbitID.SLAYER_UNLOCK_SUPERIORMOBS), varbit(ELITE_TIER_VARBIT), summary());
		String count = finishedWithMortimer() + " tasks finished with Mortimer (game value " + gameCount() + ", chat count " + history.mortimerTasks()
			+ "), pick setting: " + config.taskChoicePick();
		log.info("Slayer Suite: task choice {}", count);
		return summary() + "; " + count;
	}

	private String lacking(TaskRecord rec)
	{
		ItemGroups items = dataset.getItems();
		Set<String> owned = new HashSet<>(readiness.heldNames());
		owned.addAll(readiness.bankNames());
		List<String> lack = new ArrayList<>();
		for (ItemRule r : rec.allRules())
		{
			if (r.isRequired() && r.getAnyOf() != null && !r.getAnyOf().isEmpty() && !items.anySatisfied(r.getAnyOf(), owned))
			{
				lack.add(items.describe(r.getAnyOf()));
			}
		}
		return lack.isEmpty() ? null : "Lack " + String.join(", ", lack);
	}

	private ScoredLocation bestSpot(TaskRecord rec)
	{
		List<ScoredLocation> all = advisor.rankFor(rec);
		for (ScoredLocation s : all)
		{
			if (!s.isLocked())
			{
				return s;
			}
		}
		return all.isEmpty() ? null : all.get(0);
	}

	// ---------------------------------------------------------------- drawing

	@Override
	public Dimension render(Graphics2D g)
	{
		List<Card> cs = cards;
		Rectangle fr = frame;
		if (!open || !config.taskChoiceOverlay() || cs.isEmpty() || fr == null)
		{
			return null;
		}
		int n = cs.size();
		int[] heights = new int[n];
		int maxH = 0;
		for (int i = 0; i < n; i++)
		{
			heights[i] = layout(g, false, 0, 0, cs.get(i));
			maxH = Math.max(maxH, heights[i]);
		}
		int canvasW = client.getCanvasWidth();
		int canvasH = client.getCanvasHeight();
		int[] xs = new int[n];
		int[] ys = new int[n];
		int[] wanted = new int[n];
		if (stacked(cs))
		{
			// rows under one another: the cards go down the side of the frame, each level with its row
			int x = fr.x + fr.width + GAP;
			if (x + CARD_W > canvasW)
			{
				x = fr.x - GAP - CARD_W;
			}
			if (x < 0)
			{
				x = Math.max(0, canvasW - CARD_W);
			}
			for (int i = 0; i < n; i++)
			{
				wanted[i] = cs.get(i).option.getBounds().y;
			}
			ys = TaskChoiceMath.place(wanted, heights, CARD_GAP, canvasH);
			Arrays.fill(xs, x);
		}
		else
		{
			// columns side by side: the cards go under the frame, each under its column
			int y = fr.y + fr.height + GAP;
			if (y + maxH > canvasH)
			{
				y = fr.y - GAP - maxH;
			}
			if (y < 0)
			{
				y = Math.max(0, canvasH - maxH);
			}
			int[] widths = new int[n];
			for (int i = 0; i < n; i++)
			{
				Rectangle b = cs.get(i).option.getBounds();
				wanted[i] = b.x + (b.width - CARD_W) / 2;
				widths[i] = CARD_W;
			}
			xs = TaskChoiceMath.place(wanted, widths, CARD_GAP, canvasW);
			Arrays.fill(ys, y);
		}
		for (int i = 0; i < n; i++)
		{
			Card c = cs.get(i);
			BackgroundComponent bg = new BackgroundComponent();
			bg.setRectangle(new Rectangle(xs[i], ys[i], CARD_W, heights[i]));
			bg.render(g);
			Color accent = c.pick ? OK : c.option.bonus().present() ? TaskCardOverlay.bonusColour(c.option.bonus()) : DIM;
			g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 200));
			g.fillRect(xs[i] + 1, ys[i] + 1, CARD_W - 2, 2);
			layout(g, true, xs[i], ys[i], c);
		}
		return null;
	}

	/** True when the options sit under one another rather than beside one another. */
	private static boolean stacked(List<Card> cs)
	{
		for (int i = 1; i < cs.size(); i++)
		{
			Rectangle a = cs.get(i - 1).option.getBounds();
			Rectangle b = cs.get(i).option.getBounds();
			if (b.y < a.y + a.height / 2)
			{
				return false;
			}
		}
		return true;
	}

	/** Lays one card out top to bottom at (x, y); with draw=false it only measures. Returns the height. */
	private int layout(Graphics2D g, boolean draw, int x, int y, Card c)
	{
		FontMetrics fb = g.getFontMetrics(bold);
		FontMetrics fn = g.getFontMetrics(std);
		FontMetrics fs = g.getFontMetrics(small);
		int x0 = x + PAD;
		int cw = CARD_W - 2 * PAD;
		int cy = y + PAD;

		// the name, and the word on it
		String verdict = c.verdict;
		int vw = verdict.isEmpty() ? 0 : fb.stringWidth(verdict);
		String title = fit(fb, c.option.getName(), cw - vw - (vw > 0 ? 8 : 0));
		text(g, draw, bold, title, x0, cy + fb.getAscent(), Color.WHITE);
		if (vw > 0)
		{
			text(g, draw, bold, verdict, x0 + cw - vw, cy + fb.getAscent(), c.pick ? OK : DIM);
		}
		cy += fb.getHeight() + 1;

		// your numbers on it
		text(g, draw, c.ratesOwn ? std : small, fit(c.ratesOwn ? fn : fs, c.rates, cw), x0, cy + (c.ratesOwn ? fn : fs).getAscent(), c.ratesOwn ? Color.WHITE : DIM);
		cy += (c.ratesOwn ? fn : fs).getHeight();

		// the amount and the time it takes
		text(g, draw, small, fit(fs, c.amount, cw), x0, cy + fs.getAscent(), c.take.isEstimated() || !c.option.hasAmount() ? DIM : Color.WHITE);
		cy += fs.getHeight();

		// why the quick one is the pick
		if (c.why != null)
		{
			text(g, draw, small, fit(fs, c.why, cw), x0, cy + fs.getAscent(), OK);
			cy += fs.getHeight();
		}

		// the bonus
		Color bc = TaskCardOverlay.bonusColour(c.option.bonus());
		for (String line : c.bonus)
		{
			text(g, draw, small, fit(fs, line, cw), x0, cy + fs.getAscent(), bc);
			cy += fs.getHeight();
		}

		// what you lack, and where to go
		if (c.lack != null)
		{
			text(g, draw, small, fit(fs, c.lack, cw), x0, cy + fs.getAscent(), MISSING);
			cy += fs.getHeight();
		}
		if (c.spot != null)
		{
			text(g, draw, small, fit(fs, c.spot, cw), x0, cy + fs.getAscent(), c.spotColour);
			cy += fs.getHeight();
		}
		return cy - y + PAD - 1;
	}

	private static void text(Graphics2D g, boolean draw, Font f, String s, int x, int y, Color c)
	{
		if (!draw || s == null || s.isEmpty())
		{
			return;
		}
		g.setFont(f);
		g.setColor(Color.BLACK);
		g.drawString(s, x + 1, y + 1);
		g.setColor(c);
		g.drawString(s, x, y);
	}

	private static String fit(FontMetrics fm, String s, int max)
	{
		if (s == null)
		{
			return "";
		}
		if (fm.stringWidth(s) <= max)
		{
			return s;
		}
		String t = s;
		while (t.length() > 1 && fm.stringWidth(t + "..") > max)
		{
			t = t.substring(0, t.length() - 1);
		}
		return t.trim() + "..";
	}

	private static String fmt(double d)
	{
		return d == Math.rint(d) ? Long.toString((long) d) : String.valueOf(d);
	}
}
