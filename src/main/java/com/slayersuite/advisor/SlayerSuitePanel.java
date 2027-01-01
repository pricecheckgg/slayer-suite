package com.slayersuite.advisor;

import com.slayersuite.SlayerSuiteConfig;
import com.slayersuite.alerts.AlertEngine;
import com.slayersuite.data.ItemGroups;
import com.slayersuite.data.ItemRule;
import com.slayersuite.data.LocationRecord;
import com.slayersuite.data.SlayerDataset;
import com.slayersuite.data.TaskRecord;
import com.slayersuite.history.PointsMath;
import com.slayersuite.history.SuperiorMath;
import com.slayersuite.history.TaskHistory;
import com.slayersuite.history.TaskStats;
import com.slayersuite.readiness.Missing;
import com.slayersuite.readiness.ReadinessChecker;
import com.slayersuite.sounds.SoundPlayer;
import com.slayersuite.task.GameTaskTable;
import com.slayersuite.task.SlayerMode;
import com.slayersuite.task.TaskFinished;
import com.slayersuite.task.TaskModifier;
import com.slayersuite.task.TaskTracker;
import com.slayersuite.trip.TripTracker;
import com.slayersuite.ui.Palette;
import com.slayersuite.ui.PanelText;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import javax.inject.Inject;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.plaf.basic.BasicToggleButtonUI;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Experience;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.materialtabs.MaterialTab;
import net.runelite.client.ui.components.materialtabs.MaterialTabGroup;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.ImageUtil;

/**
 * The side panel, two tabs. Task: the task, the supplies when they run short, the spots ranked
 * for the account with a Go button each, the way to the pinned one, then teleports, points and
 * history. Loot: the Slayer level, the week, this task, this level, every level reached, every
 * monster, and all time.
 *
 * A line is a name or a number with its unit. What explains a number sits in the tooltip of that
 * number. Built on the Swing thread from what the other parts cache for it; it never asks the game.
 */
@Slf4j
public class SlayerSuitePanel extends PluginPanel
{
	private static final Color BG = ColorScheme.DARK_GRAY_COLOR;
	private static final Color CARD = ColorScheme.DARKER_GRAY_COLOR;
	private static final Color CARD_CHOSEN = new Color(44, 54, 60);
	private static final Color ACCENT = Palette.ACCENT;
	private static final Color OK = Palette.OK;
	private static final Color WARN = Palette.WARN;
	private static final Color BAD = Palette.BAD;
	private static final Color DIM = Palette.DIM;
	private static final Color GOLD = Palette.GOLD;
	private static final Color MISSED = Palette.MISSED;
	private static final Color TAG_BG = new Color(55, 55, 55);
	private static final Color TAG_HOVER = new Color(68, 68, 68);
	private static final Color TILE_BG = new Color(36, 36, 36);
	private static final Color TRACK = new Color(50, 50, 50);
	private static final Color PROGRESS = new Color(80, 150, 80);
	private static final Color QUIET_BAR = new Color(105, 105, 105);
	/** The label column of the label and value rows. */
	private static final int KEY_WIDTH = 58;
	private static final int FULL_LEVEL_CARDS = 3;
	/** Text width that fits a card; measured from the real viewport at each rebuild. */
	private static volatile int WRAP = PluginPanel.PANEL_WIDTH - 60;

	private final Advisor advisor;
	private final TaskTracker tracker;
	private final TaskHistory history;
	private final ReadinessChecker readiness;
	private final SlayerDataset dataset;
	private final SlayerSuiteConfig config;
	private final ConfigManager configManager;
	private final ClientThread clientThread;
	private final HouseScanner house;
	private final PluginOverlap overlap;
	private final SlayerMode mode;
	private final TripTracker trip;
	private final EventBus eventBus;
	private final AlertEngine alerts;
	private final SoundPlayer sounds;
	private final ItemManager itemManager;

	private final JPanel content = new JPanel();
	private final JPanel lootContent = new JPanel();
	private final Timer timer;
	private String lastSignature = "";
	private String lastLootSignature = "";
	/** False while the Loot tab was last drawn before the game had reported the Slayer level. */
	private boolean lootLevelKnown;
	/** How many older levels are listed, and which of them are opened into full cards (by their time). */
	private int olderLevelsShown = 10;
	private final Set<Long> openedLevels = new HashSet<>();
	private final Set<String> openedMonsters = new HashSet<>();
	/** Item names looked up on the client thread for drops that were stored without one; this thread only reads them. */
	private final Map<Integer, String> resolvedNames = new ConcurrentHashMap<>();
	/** Where the user was before the last rebuild, re-applied while the wrapped text settles. */
	private int restoreValue;
	private boolean restoreBottom;
	private long restoreUntil;

	@Inject
	public SlayerSuitePanel(Advisor advisor, TaskTracker tracker, TaskHistory history, ReadinessChecker readiness, SlayerDataset dataset,
		SlayerSuiteConfig config, ConfigManager configManager, ClientThread clientThread, HouseScanner house, PluginOverlap overlap, SlayerMode mode, TripTracker trip,
		EventBus eventBus, AlertEngine alerts, SoundPlayer sounds, ItemManager itemManager)
	{
		super(true);
		this.itemManager = itemManager;
		this.eventBus = eventBus;
		this.alerts = alerts;
		this.sounds = sounds;
		this.trip = trip;
		this.mode = mode;
		this.house = house;
		this.overlap = overlap;
		this.advisor = advisor;
		this.tracker = tracker;
		this.history = history;
		this.readiness = readiness;
		this.dataset = dataset;
		this.config = config;
		this.configManager = configManager;
		this.clientThread = clientThread;
		setLayout(new BorderLayout());
		setBackground(BG);
		setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(BG);
		lootContent.setLayout(new BoxLayout(lootContent, BoxLayout.Y_AXIS));
		lootContent.setBackground(BG);
		JPanel display = new JPanel(new BorderLayout());
		display.setOpaque(false);
		MaterialTabGroup tabs = new MaterialTabGroup(display);
		tabs.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
		MaterialTab taskTab = new MaterialTab("Task", tabs, content);
		MaterialTab lootTab = new MaterialTab("Loot", tabs, lootContent);
		taskTab.setOnSelectEvent(() ->
		{
			SwingUtilities.invokeLater(() -> rebuild(true));
			return true;
		});
		lootTab.setOnSelectEvent(() ->
		{
			rebuildLoot(true);
			return true;
		});
		tabs.addTab(taskTab);
		tabs.addTab(lootTab);
		tabs.select(taskTab);
		JPanel top = new JPanel(new BorderLayout());
		top.setOpaque(false);
		top.add(tabs, BorderLayout.NORTH);
		top.add(display, BorderLayout.CENTER);
		add(top, BorderLayout.NORTH);
		// Wrapped text reports its final height a layout pass or two after a rebuild; each time the
		// content grows inside the restore window, put the scrollbar back where the user had it.
		ComponentAdapter keepPlace = new ComponentAdapter()
		{
			@Override
			public void componentResized(ComponentEvent e)
			{
				if (System.currentTimeMillis() < restoreUntil)
				{
					applyRestore();
				}
			}
		};
		content.addComponentListener(keepPlace);
		lootContent.addComponentListener(keepPlace);
		timer = new Timer(4000, e -> rebuild());
		timer.setRepeats(true);
		rebuild(true);
	}

	@Override
	public void onActivate()
	{
		rebuild(true);
		timer.start();
	}

	@Override
	public void onDeactivate()
	{
		timer.stop();
	}

	public void refreshLater()
	{
		SwingUtilities.invokeLater(this::rebuild);
	}

	// ================================================================ drawing

	/** RuneLite's own scroll pane around this panel, found once it exists. */
	private JScrollPane scroll()
	{
		Container c = getParent();
		while (c != null)
		{
			if (c instanceof JScrollPane)
			{
				return (JScrollPane) c;
			}
			c = c.getParent();
		}
		return null;
	}

	/** Puts the scrollbar back: at the very bottom if the user was there, else at the saved value. */
	private void applyRestore()
	{
		JScrollPane sp = scroll();
		if (sp == null)
		{
			return;
		}
		JScrollBar bar = sp.getVerticalScrollBar();
		int target = restoreBottom ? bar.getMaximum() - bar.getVisibleAmount() : restoreValue;
		if (bar.getValue() != target)
		{
			bar.setValue(Math.max(0, target));
		}
	}

	/**
	 * Draws a tab again and keeps the scrollbar where it was. The rows are built before the old ones
	 * go, so a failure leaves the tab as it was: false then, and the caller forgets its signature so
	 * the next pass tries again.
	 */
	private boolean redraw(JPanel tab, Supplier<List<Component>> page)
	{
		JScrollPane scroll = scroll();
		int scrollValue = 0;
		boolean atBottom = false;
		if (scroll != null)
		{
			JScrollBar bar = scroll.getVerticalScrollBar();
			scrollValue = bar.getValue();
			atBottom = bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - 4;
		}
		if (getWidth() > 60)
		{
			WRAP = getWidth() - 36;
		}
		List<Component> rows;
		try
		{
			rows = page.get();
		}
		catch (RuntimeException e)
		{
			log.debug("Slayer Suite: the panel could not be drawn", e);
			return false;
		}
		tab.removeAll();
		for (Component row : rows)
		{
			tab.add(row);
		}
		tab.revalidate();
		tab.repaint();
		if (scroll != null)
		{
			restoreValue = scrollValue;
			restoreBottom = atBottom;
			restoreUntil = System.currentTimeMillis() + 800;
			SwingUtilities.invokeLater(() ->
			{
				applyRestore();
				SwingUtilities.invokeLater(this::applyRestore);
			});
		}
		return true;
	}

	/** Everything the Task tab shows, flattened; when it has not changed the tab is left alone (no flicker, no scroll jump). */
	private String signature()
	{
		StringBuilder sb = new StringBuilder();
		TaskRecord rec = tracker.getRecord();
		sb.append(tracker.getTaskName()).append('|').append(tracker.getRemaining()).append('|').append(tracker.getInitial()).append('|')
			.append(tracker.etaMillis() / 60_000L).append('|').append(Math.round(tracker.effectiveKph())).append('|')
			.append(tracker.getSlayerPoints()).append('|').append(tracker.getTaskStreak()).append('|').append(tracker.getMortimerTasks()).append('|')
			.append(mode.describe()).append('|').append(Math.round(tracker.rollChance() * 100)).append('|')
			.append(rec == null ? "" : rec.getKey()).append('|').append(readiness.getMissing().size()).append('|').append(readiness.heldNames().size()).append('|');
		TripTracker.Projection proj = trip.getProjection();
		if (proj != null)
		{
			sb.append(proj.getKillsUntilDry()).append('|').append(proj.getShortfall()).append('|').append(proj.getLines()).append('|');
		}
		for (ScoredLocation s : advisor.filtered())
		{
			sb.append(s.getLocation().getName()).append(':').append(s.getScore()).append(':').append(s.getTravel()).append(',');
		}
		LocationRecord dest = advisor.getDestination();
		sb.append('|').append(dest == null ? "" : dest.getName()).append('|').append(advisor.isArrived()).append('|')
			.append(advisor.cachedDistance() / 25).append('|').append(advisor.getNextStep()).append('|');
		for (TravelOption o : advisor.cachedTravelOptions(dest == null && advisor.best() != null ? advisor.best().getLocation() : dest))
		{
			sb.append(o.getLabel()).append(':').append(o.getStatus()).append(',');
		}
		sb.append('|').append(house.summary()).append('|').append(readiness.anythingRemembered()).append('|').append(overlap.active()).append('|')
			.append(history.getAssignmentKills()).append('|').append(history.getSessionKills()).append('|').append(history.getAdvice()).append('|')
			.append(config.filterCannon()).append(config.filterMulti()).append(config.filterSafespot()).append(config.filterNoWilderness()).append(config.hideLocked()).append(config.autoDestination());
		return sb.toString();
	}

	private void rebuild()
	{
		rebuild(false);
	}

	private void rebuild(boolean force)
	{
		if (lootContent.isShowing())
		{
			rebuildLoot(force);
			return;
		}
		String sig = signature();
		if (!force && sig.equals(lastSignature))
		{
			return;
		}
		lastSignature = redraw(content, this::taskPage) ? sig : "";
	}

	/**
	 * What can move the Loot tab, from values that cost nothing to read. The readers that add up the
	 * logs and parse every stored task run only when the tab is drawn.
	 */
	private String lootSignature()
	{
		return configManager.getRSProfileKey() + "|" + LocalDate.now(ZoneId.systemDefault()) + "|" + tracker.getTaskName() + "|" + tracker.getRemaining() + "|" + tracker.getTaskStreak() + "|"
			+ history.getAssignmentKills() + "|" + history.getAssignmentXp() + "|" + history.getAssignmentGp() + "|" + history.getAssignmentMs() / 60_000L + "|"
			+ history.getAssignmentMissedValue() + "|" + history.getSessionKills() + "|" + history.getFloorValue() + "|"
			+ olderLevelsShown + "|" + openedLevels + "|" + openedMonsters;
	}

	private void rebuildLoot(boolean force)
	{
		String sig = lootSignature();
		// until the game has reported the Slayer level nothing in the signature says that it has, so look
		if (!force && sig.equals(lastLootSignature) && (lootLevelKnown || history.lootSummary().getSlayerXp() < 0))
		{
			return;
		}
		lastLootSignature = redraw(lootContent, this::lootPage) ? sig : "";
	}

	// ================================================================ the Task tab

	private List<Component> taskPage()
	{
		List<Component> page = new ArrayList<>();
		TaskRecord rec = tracker.getRecord();
		TaskHistory.LootSummary sum = history.lootSummary();
		List<String> clash = overlap.active();
		if (!clash.isEmpty() && config.overlapNotice())
		{
			page.add(overlapCard(clash));
			page.add(gap(8));
		}
		page.add(taskCard(rec, sum.getSlayerXp()));
		if (!tracker.hasTask() && advisor.loopActive() && advisor.getDestination() != null)
		{
			page.add(gap(10));
			page.add(title("Between tasks", null, "The route carries on to the bank and the master. Settings, Route, After a task changes it or switches it off."));
			page.add(loopCard());
		}
		if (tracker.hasTask())
		{
			TripTracker.Projection proj = trip.getProjection();
			if (proj != null && proj.getKillsUntilDry() >= 0 && proj.getShortfall() > 0)
			{
				page.add(gap(10));
				page.add(title("Supplies"));
				page.add(suppliesCard(proj));
			}
			page.add(gap(10));
			page.add(whereTitle());
			page.add(filters());
			page.add(gap(4));
			if (tracker.getTaskLocation() != null && !tracker.getTaskLocation().isEmpty())
			{
				page.add(wrap("Konar: " + tracker.getTaskLocation() + " only", DIM));
				page.add(gap(4));
			}
			List<ScoredLocation> list = advisor.filtered();
			if (list.isEmpty())
			{
				JPanel none = card(false);
				none.add(rec == null ? wrap("No data for this task", DIM)
					: advisor.ranked().isEmpty() ? tip(wrap("No spots known for this task", DIM), "The wiki has no location data for it yet, so there is nothing to rank or pin.")
					: wrap("No spot matches the filters", DIM));
				page.add(none);
			}
			int shown = 0;
			for (ScoredLocation s : list)
			{
				if (shown == 12)
				{
					page.add(tip(wrap(PanelText.plural(list.size() - 12, "more spot") + " hidden", DIM), "The list stops at twelve. Narrow the filters to see the rest."));
					break;
				}
				page.add(spotCard(s));
				page.add(gap(4));
				shown++;
			}
			if (config.hideLocked())
			{
				List<String> locked = new ArrayList<>();
				for (ScoredLocation s : advisor.ranked())
				{
					if (s.isLocked())
					{
						String why = PanelText.needs(s.getReasons());
						locked.add(s.getLocation().getName() + (why == null ? "" : ": " + PanelText.lowerFirst(why)));
					}
				}
				if (!locked.isEmpty())
				{
					page.add(wrap("Locked: " + String.join("; ", locked), DIM));
				}
			}
			LocationRecord dest = advisor.getDestination();
			if (dest == null && advisor.best() != null)
			{
				dest = advisor.best().getLocation();
			}
			if (dest != null)
			{
				page.add(gap(8));
				page.add(title("Getting there", null, "Routes know doors, stairs, ladders, caves and the Agility shortcuts you can use."));
				page.add(travelCard(dest));
			}
		}
		page.add(gap(10));
		page.add(title("Teleports"));
		page.add(teleportsCard());
		TaskHistory.PointsSummary ps = history.getPointsSummary();
		if (ps != null && ps.getPoints() > 0)
		{
			JPanel points = pointsCard(ps, sum);
			if (points.getComponentCount() > 0)
			{
				page.add(gap(10));
				page.add(title("Points", null, tracker.isStorageUnlocked() ? "Task storage is unlocked: a stored task keeps its numbers." : null));
				page.add(points);
			}
		}
		page.add(gap(10));
		page.add(title("History"));
		page.add(historyCard());
		page.add(gap(10));
		page.add(title("Test", null, "Each button shows the real thing. Nothing is recorded."));
		page.add(testCard());
		return page;
	}

	/** Other plugins that do a job this one does, by name; what each doubles is in its tooltip. */
	private JPanel overlapCard(List<String> clash)
	{
		JPanel p = card(false);
		p.add(tip(label("Turn these plugins off", small(), WARN), "They do jobs this plugin does, so overlays and alerts come twice."));
		for (String c : clash)
		{
			int colon = c.indexOf(':');
			p.add(tip(wrap(colon > 0 ? c.substring(0, colon) : c, Color.WHITE), colon > 0 ? PanelText.sentence(c.substring(colon + 1)) : null));
		}
		return p;
	}

	// ---------------------------------------------------------------- task card

	private JPanel taskCard(TaskRecord rec, int slayerXp)
	{
		JPanel p = card(false);
		if (!tracker.hasTask())
		{
			p.add(tip(label("No slayer task", bold(), Color.WHITE), "With a task, its spots and the way there show here."));
			return p;
		}
		JPanel head = new Row(new BorderLayout(8, 0));
		if (rec != null && rec.getIconItemId() != null)
		{
			head.add(sprite(rec.getIconItemId(), 1, false), BorderLayout.WEST);
		}
		JPanel names = column();
		names.add(wrap(rec != null ? rec.title() : PanelText.cap(tracker.getTaskName()), Color.WHITE, bold()));
		names.add(gap(2));
		names.add(tip(tag(mode.active() ? "slaying" : "dormant", mode.active() ? OK : DIM), PanelText.modeWhy(mode.describe(), mode.active())));
		head.add(names, BorderLayout.CENTER);
		p.add(head);
		p.add(gap(6));

		int remaining = tracker.getRemaining();
		int initial = Math.max(tracker.getInitial(), remaining);
		JProgressBar bar = progress(Math.max(initial, 1), Math.max(0, initial - remaining), remaining + " left of " + initial, PROGRESS);
		p.add(bar);
		p.add(gap(6));

		long eta = tracker.etaMillis();
		double kph = tracker.effectiveKph();
		String from = kph <= 0 ? "No rate yet: two kills this session, or history on this task, give one."
			: tracker.isEtaFromHistory() ? "From your history on this task, until this session has kills of its own."
			: "From your kills over the last fifteen minutes.";
		List<Cell> cells = new ArrayList<>();
		cells.add(new Cell("eta", eta < 0 ? "--" : TaskTracker.formatDuration(eta)).tip(from));
		cells.add(new Cell("rate", PanelText.rate(kph)).tip(from));
		if (tracker.getSlayerPoints() > 0)
		{
			cells.add(new Cell("points", String.format("%,d", tracker.getSlayerPoints())));
			cells.add(new Cell("streak", Integer.toString(tracker.getTaskStreak())));
		}
		p.add(tiles(cells));
		p.add(gap(6));

		if (rec != null)
		{
			if (rec.getStyle() != null)
			{
				p.add(kv("Style", rec.getStyle(), Color.WHITE));
			}
			if (!rec.getSuperiors().isEmpty())
			{
				List<String> others = rec.getSuperiors().subList(1, rec.getSuperiors().size());
				p.add(kv("Superior", rec.getSuperiors().get(0), Color.WHITE, others.isEmpty() ? null : "Also " + String.join(", ", others) + "."));
			}
			String needs = PanelText.needs(rec.getSlayerLevel(), slayerXp < 0 ? -1 : Experience.getLevelForXp(slayerXp), rec.getOtherRequirements());
			if (needs != null)
			{
				p.add(kv("Needs", needs, DIM));
			}
		}
		TaskModifier mod = tracker.getModifier();
		if (mod.present())
		{
			p.add(kv("Bonus", mod.label(), ACCENT));
			if (mod.getKind() == TaskModifier.Kind.SUPERIOR_CHANCE && rec != null && rec.getSlayerLevel() != null)
			{
				int req = rec.getSlayerLevel();
				p.add(kv("Odds", "heart or gem " + SuperiorMath.odds(SuperiorMath.heartOrGem(req, mod.getValue())) + ", any unique " + SuperiorMath.odds(SuperiorMath.anyUnique(req, mod.getValue())), Color.WHITE,
					"Per superior, with the bonus. Without it: heart or gem " + SuperiorMath.odds(SuperiorMath.heartOrGem(req, 0)) + ", any unique " + SuperiorMath.odds(SuperiorMath.anyUnique(req, 0)) + "."));
			}
		}
		if (tracker.getGameTask() != null && tracker.rollChance() > 0)
		{
			String master = GameTaskTable.masterName(tracker.getGameTask().getMasterId());
			p.add(kv("Rolled", Math.round(tracker.rollChance() * 100) + "% by " + master, DIM, "How often " + master + " gives this task."));
		}
		TaskHistory.PointsSummary ps = history.getPointsSummary();
		if (ps != null)
		{
			for (String advice : ps.getTips())
			{
				PanelText.Line line = PanelText.tip(advice);
				p.add(line == null ? wrap(advice, DIM) : kv(line.getKey(), line.getText(), Color.WHITE, line.getWhy()));
			}
		}

		// what is wrong with the gear and the supplies: a dot per problem, the reason in its tooltip
		List<JComponent> problems = new ArrayList<>();
		if (rec != null)
		{
			ItemGroups items = dataset.getItems();
			List<Missing> missing = readiness.getMissing();
			for (ItemRule rule : rec.allRules())
			{
				if (rule.getAnyOf() == null || rule.getAnyOf().isEmpty() || items.anySatisfied(rule.getAnyOf(), readiness.heldNames()))
				{
					continue;
				}
				String what = items.describe(rule.getAnyOf());
				boolean inBank = false;
				for (Missing m : missing)
				{
					inBank |= m.isInBank() && what.equals(m.getLabel());
				}
				problems.add(dotRow(rule.isRequired() ? BAD : WARN, PanelText.lacking(what), PanelText.lackingWhy(rule.isRequired(), rule.getWhy(), inBank)));
			}
			for (Missing m : missing)
			{
				if (m.getLabel().startsWith("Food") || m.getLabel().startsWith("Prayer") || m.getLabel().startsWith("Cannon") || m.getLabel().startsWith("Leave") || m.getLabel().startsWith("Dwarf"))
				{
					problems.add(dotRow(m.isRequired() ? BAD : WARN, PanelText.problem(m.getLabel(), items.label("cannonballs")), PanelText.sentence(m.getWhy())));
				}
			}
			TripTracker.Projection proj = trip.getProjection();
			if (proj != null && proj.getKillsUntilDry() >= 0 && proj.getShortfall() == 0)
			{
				problems.add(dotRow(OK, "Supplies last the task", PanelText.cap(proj.getLimitingResource()) + " first, after " + PanelText.plural(proj.getKillsUntilDry(), "kill") + "."));
			}
		}
		if (!problems.isEmpty())
		{
			p.add(gap(6));
			for (JComponent row : problems)
			{
				p.add(row);
			}
		}
		return p;
	}

	// ---------------------------------------------------------------- supplies

	/** Shown only when something runs out before the task does: which, by how much, then how far each supply reaches. */
	private JPanel suppliesCard(TripTracker.Projection proj)
	{
		JPanel sc = card(false);
		int remaining = tracker.getRemaining();
		String rates = proj.isFromHistory() ? " Rates are from your history until five kills this session." : "";
		sc.add(tip(wrap(PanelText.shortBy(proj.getLimitingResource(), proj.getShortfall()), WARN, bold()), "Bank after this trip." + rates));
		for (TripTracker.Resource r : proj.getResources())
		{
			long lasts = r.getLastsKills();
			boolean enough = lasts >= remaining;
			sc.add(gap(5));
			sc.add(tip(pair(r.getName(), Color.WHITE, lasts < 0 ? r.getRate() : PanelText.plural(lasts, "kill"), lasts < 0 || enough ? DIM : WARN),
				PanelText.cap(r.getHave()) + (lasts < 0 ? "." : ", " + r.getRate() + ".") + rates));
			if (lasts >= 0 && remaining > 0)
			{
				sc.add(gap(2));
				sc.add(miniBar(Math.min(1.0, lasts / (double) remaining), enough ? QUIET_BAR : WARN));
			}
		}
		return sc;
	}

	// ---------------------------------------------------------------- filters

	/** The title of the spot list. Auto pin sits at its other end: it is a habit of the plugin, not a filter on the list. */
	private JComponent whereTitle()
	{
		JPanel row = new Row(new Ends(6));
		row.setBorder(BorderFactory.createEmptyBorder(2, 2, 4, 0));
		row.add(tip(label("WHERE TO GO", small(), ACCENT), "Ranked for your account: quests, levels, teleports, the trip from where you stand, your own rates. Best first."));
		row.add(setting(new Check("Auto pin", config.autoDestination()), "autoDestination", "Pins the best spot on the world map when a task is given."));
		return row;
	}

	/** Two kinds of filter, each on its own line: what a spot must have, and what to leave out. */
	private JPanel filters()
	{
		JPanel p = column();
		p.add(filterRow("Only", "List only the spots that have every one of these.",
			setting(new Chip("Cannon", config.filterCannon()), "filterCannon", "Only spots where a cannon can be set up."),
			setting(new Chip("Multi", config.filterMulti()), "filterMulti", "Only multicombat spots."),
			setting(new Chip("Safespot", config.filterSafespot()), "filterSafespot", "Only spots with a safespot.")));
		p.add(gap(3));
		p.add(filterRow("Hide", "Leave these spots out of the list.",
			setting(new Chip("Wilderness", config.filterNoWilderness()), "filterNoWilderness", "Hide Wilderness spots."),
			setting(new Chip("Locked", config.hideLocked()), "hideLocked", "Hide spots that need a quest, diary or level you lack.")));
		return p;
	}

	private static JPanel filterRow(String kind, String tip, JToggleButton... chips)
	{
		JPanel row = new Row(new Flow(4, 3));
		row.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 0));
		JLabel l = label(kind, small(), DIM);
		l.setPreferredSize(new Dimension(Math.max(28, l.getPreferredSize().width), l.getPreferredSize().height));
		l.setToolTipText(tip);
		row.add(l);
		for (JToggleButton chip : chips)
		{
			row.add(chip);
		}
		return row;
	}

	/** Wires a switch to its setting. */
	private <T extends JToggleButton> T setting(T b, String key, String tip)
	{
		b.setToolTipText(tip);
		b.addItemListener(e -> configManager.setConfiguration(SlayerSuiteConfig.GROUP, key, b.isSelected()));
		return b;
	}

	// ---------------------------------------------------------------- spot cards

	/**
	 * A spot: its name and button, what it has, how to get there and how long, then your own rates.
	 * The pinned one carries the accent bar and the Unpin button and says nothing more about it.
	 */
	private JPanel spotCard(ScoredLocation s)
	{
		LocationRecord l = s.getLocation();
		boolean chosen = Advisor.sameLocation(l, advisor.getDestination());
		boolean here = Advisor.sameLocation(l, tracker.getCurrentLocation());
		JPanel p = card(chosen);
		JPanel head = new Row(new BorderLayout(6, 0));
		head.add(wrap(l.getName(), s.isLocked() ? DIM : Color.WHITE, bold()), BorderLayout.CENTER);
		if (l.hasCoordinates() && !here)
		{
			JButton go = button(chosen ? "Unpin" : "Go", chosen ? "Takes the pin off the map." : "Pins this spot and shows the way.");
			go.addActionListener(e -> clientThread.invokeLater(() ->
			{
				if (chosen)
				{
					advisor.clearDestination();
				}
				else
				{
					advisor.setDestination(l);
				}
			}));
			JPanel east = new JPanel(new BorderLayout());
			east.setOpaque(false);
			east.add(go, BorderLayout.NORTH);
			head.add(east, BorderLayout.EAST);
		}
		p.add(head);

		TaskRecord rec = tracker.getRecord();
		boolean immune = rec != null && rec.cannonImmune();
		List<JLabel> has = new ArrayList<>();
		if (s.isWilderness())
		{
			has.add(label("Wilderness", small(), WARN));
		}
		for (String word : PanelText.spotHas(l.getCannon(), immune, l.getMulticombat(), l.getSafespot(), l.getSpawnCount()))
		{
			JLabel w = label(word, small(), DIM);
			if (word.startsWith("cannon ("))
			{
				w.setToolTipText("A cannon can be set up here, but these monsters are immune to it.");
			}
			has.add(w);
		}
		if (!has.isEmpty())
		{
			p.add(words(has));
		}

		String needs = s.isLocked() ? PanelText.needs(s.getReasons()) : null;
		if (needs != null)
		{
			p.add(wrap(needs, BAD));
		}
		else if (here)
		{
			p.add(wrap("You are here", OK));
		}
		else
		{
			p.add(wrap(PanelText.travel(s.getTravel(), s.getTravelSeconds() >= 0 ? LocationScorer.travelWords(s.getTravelSeconds()) : null), Color.WHITE));
		}
		if (s.getOwnRate() != null)
		{
			p.add(tip(wrap(PanelText.ownRate(s.getOwnRate()), DIM), "Your own kills and loot per hour at this spot."));
		}
		return p;
	}

	// ---------------------------------------------------------------- the way there

	/** The spot the route leads to, the next step, and every way to it with what this account has of each. */
	private JPanel travelCard(LocationRecord dest)
	{
		JPanel p = card(false);
		p.add(wrap(dest.getName(), Color.WHITE, bold()));
		route(p, Advisor.sameLocation(dest, advisor.getDestination()), null);
		List<TravelOption> options = advisor.cachedTravelOptions(dest);
		p.add(gap(options.isEmpty() ? 2 : 6));
		if (options.isEmpty())
		{
			p.add(wrap("No teleports known for this spot", DIM));
		}
		List<String> unknown = new ArrayList<>();
		for (TravelOption o : options)
		{
			if (o.getStatus().startsWith("not seen yet") || o.getStatus().startsWith("house not scanned"))
			{
				unknown.add(o.getLabel().replace("House: ", ""));
				continue;
			}
			// white when it can be used now, amber when it can after one more step, dim when it cannot
			boolean step = o.isUsable() && (o.getStatus().startsWith("needs") || o.getStatus().contains("no quick"));
			p.add(tip(pair(o.getLabel(), o.isUsable() ? Color.WHITE : DIM, PanelText.wayStatus(o.getLabel(), o.getStatus()), step ? WARN : DIM), PanelText.wayWhy(o.getHops(), o.getStatus())));
			p.add(gap(2));
		}
		if (!unknown.isEmpty())
		{
			boolean bank = !readiness.anythingRemembered();
			boolean houseUnknown = !house.scanned();
			String where = bank && houseUnknown ? "Open your bank and stand in your house once" : bank ? "Open your bank once" : "Stand in your house once";
			p.add(gap(2));
			p.add(tip(wrap("Not checked: " + String.join(", ", unknown), DIM), where + " and these fill in."));
		}
		if (advisor.getDestination() != null)
		{
			p.add(gap(6));
			JButton clear = button("Clear pin", "Takes the pin off the map.");
			clear.addActionListener(e -> clientThread.invokeLater(advisor::clearDestination));
			p.add(clear);
		}
		return p;
	}

	/** Where the loop guide is taking you between tasks: the leg, then the same distance and next step as any pin. */
	private JPanel loopCard()
	{
		JPanel p = card(false);
		String leg = advisor.loopText();
		p.add(wrap(leg, Color.WHITE, bold()));
		route(p, true, leg);
		return p;
	}

	/** Under a destination's name: that you are there, or how far it is and the one thing to do next. */
	private void route(JPanel p, boolean pinned, String leg)
	{
		if (!pinned)
		{
			return;
		}
		if (advisor.isArrived())
		{
			p.add(wrap("You are there", OK));
			return;
		}
		int dist = advisor.cachedDistance();
		if (dist >= 0)
		{
			p.add(wrap(PanelText.distance(dist, advisor.cachedDirection()), DIM));
		}
		String step = PanelText.step(advisor.getNextStep(), leg);
		if (!step.isEmpty())
		{
			p.add(gap(6));
			p.add(callout(step));
		}
	}

	// ---------------------------------------------------------------- teleports, points, history, tests

	/** What is remembered of the house, and a nudge for whatever has not been seen yet. A bank that has been seen says nothing. */
	private JPanel teleportsCard()
	{
		JPanel p = card(false);
		if (house.scanned())
		{
			String seen = house.summary();
			p.add(kv("House", seen.startsWith("House scanned:") ? "no teleport furniture" : seen, DIM));
		}
		else
		{
			p.add(kv("House", "stand in it once", WARN, "Its teleports are remembered from then on."));
		}
		if (!readiness.anythingRemembered())
		{
			p.add(kv("Bank", "open it once", WARN, "Your jewellery and tablets are remembered from then on."));
		}
		return p;
	}

	/**
	 * Points beyond what the task card shows: the session, the next bonus tasks, what a skip costs,
	 * what was spent, and the blocks that would raise your rate. Points and streak are tiles here
	 * only when the task card is not showing them.
	 */
	private JPanel pointsCard(TaskHistory.PointsSummary ps, TaskHistory.LootSummary sum)
	{
		JPanel p = card(false);
		if (!tracker.hasTask())
		{
			List<Cell> cells = new ArrayList<>();
			cells.add(new Cell("points", String.format("%,d", ps.getPoints())));
			cells.add(new Cell("streak", Integer.toString(ps.getStreak())));
			p.add(tiles(cells));
			p.add(gap(6));
		}
		int gained = tracker.getPointsAtSessionStart() > 0 ? tracker.getSlayerPoints() - tracker.getPointsAtSessionStart() : 0;
		if (gained != 0)
		{
			p.add(kv("Session", (gained > 0 ? "+" : "") + gained, Color.WHITE));
		}
		int mortimer = history.mortimerTasks();
		if (mortimer > 0)
		{
			p.add(kv("Mortimer", PanelText.plural(mortimer, "task"), Color.WHITE));
		}
		String at = "At " + ps.getMaster() + ".";
		if (ps.getNextBonusPoints() > 0 && !(ps.getBigPoints() > 0 && ps.getBigTask() == ps.getNextBonusTask()))
		{
			p.add(kv("Task " + ps.getNextBonusTask(), "+" + ps.getNextBonusPoints(), Color.WHITE, at));
		}
		if (ps.getBigPoints() > 0)
		{
			int left = ps.getBigTask() - ps.getStreak();
			boolean timed = ps.getMsPerTask() > 0;
			p.add(kv("Task " + ps.getBigTask(), "+" + ps.getBigPoints() + ", in " + PanelText.plural(left, "task") + (timed ? ", " + TaskTracker.formatDuration(left * ps.getMsPerTask()) : ""), Color.WHITE,
				at + (timed ? " The time is from your average per task." : "")));
		}
		if (ps.getSkipPaybackTasks() > 0)
		{
			p.add(kv("Skip", PointsMath.SKIP_COST + " points, worth " + String.format("%.1f", ps.getSkipPaybackTasks()) + " tasks", Color.WHITE, "At " + ps.getMaster() + "'s average points per task."));
		}
		long spent = sum.getSkipPoints() + sum.getBlockPoints() + sum.getOtherPoints();
		if (spent > 0)
		{
			List<String> parts = new ArrayList<>();
			if (sum.getSkips() > 0)
			{
				parts.add(sum.getSkipPoints() + " on " + PanelText.plural(sum.getSkips(), "skip"));
			}
			if (sum.getBlocks() > 0)
			{
				parts.add(sum.getBlockPoints() + " on " + PanelText.plural(sum.getBlocks(), "block"));
			}
			if (sum.getOtherPoints() > 0)
			{
				parts.add(sum.getOtherPoints() + " at the shop");
			}
			p.add(kv("Spent", String.join(", ", parts), DIM));
		}
		if (!ps.getBlocks().isEmpty())
		{
			p.add(gap(6));
			p.add(tip(caption("Worth blocking", DIM), "What your xp/h would gain without the task. A block costs " + PointsMath.BLOCK_COST + " points; a task you have blocked already still shows."));
			p.add(gap(2));
			for (TaskHistory.BlockRow b : ps.getBlocks())
			{
				p.add(tip(pair(b.getName(), Color.WHITE, "+" + Math.round(b.getGainPct()) + "% xp/h", OK),
					Math.round(b.getShare() * 100) + "% of " + ps.getMaster() + "'s tasks. " + PanelText.gp(Math.round(b.getXpPerHour())) + " xp/h on it, your median is " + PanelText.gp(Math.round(ps.getMedianXpPerHour())) + "."));
				p.add(gap(2));
			}
		}
		return p;
	}

	/** The last ten tasks: the name with how many were done, and your rates. The rest of each is in its tooltip and on the Loot tab. */
	private JPanel historyCard()
	{
		JPanel p = card(false);
		List<TaskStats> all = history.all();
		TaskStats cur = history.snapshot();
		if (cur != null)
		{
			all.removeIf(t -> t.getKey() != null && t.getKey().equals(cur.getKey()));
			all.add(0, cur);
		}
		all.sort((a, b) -> Long.compare(b.getLastSeen(), a.getLastSeen()));
		if (!history.getLastReport().isEmpty())
		{
			JButton copy = button("Copy last report", history.getLastReport());
			copy.addActionListener(e ->
			{
				if (history.copyLastReport())
				{
					copy.setText("Copied");
				}
			});
			p.add(copy);
			p.add(gap(6));
		}
		if (all.isEmpty())
		{
			p.add(label("No tasks recorded", small(), DIM));
			return p;
		}
		int shown = 0;
		for (TaskStats t : all)
		{
			if (shown++ == 10)
			{
				p.add(wrap(PanelText.plural(all.size() - 10, "more task") + " on the Loot tab", DIM));
				break;
			}
			JPanel text = column();
			text.add(pair(t.getName() == null ? t.getKey() : t.getName(), Color.WHITE, PanelText.plural(t.getTasksFinished(), "task"), DIM));
			text.add(wrap(t.hasRate() ? PanelText.rates(t.killsPerHour(), t.xpPerHour(), t.gpPerHour()) : PanelText.kills(t.getKills()) + ", no rate yet", DIM));
			JPanel row = iconed(taskIcon(t), text);
			row.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
			p.add(tip(row, PanelText.historyWhy(t)));
		}
		return p;
	}

	private JPanel testCard()
	{
		JPanel p = card(false);
		JPanel row = new Row(new GridLayout(0, 2, 4, 4));
		String task = tracker.hasTask() ? tracker.getTaskName() : "Test task";
		JButton done = button("Task complete", "The task complete card and its sound.");
		done.addActionListener(e -> clientThread.invokeLater(() -> eventBus.post(new TaskFinished(task, 20, 12, true))));
		JButton sup = button("Superior", "The whole superior alert on the nearest monster.");
		sup.addActionListener(e -> clientThread.invokeLater(tracker::testSuperior));
		JButton level = button("Level up", "The level up card.");
		level.addActionListener(e -> clientThread.invokeLater(history::testLevelUp));
		JButton alert = button("Alert", "A critical alert: banner, notification and beep.");
		alert.addActionListener(e -> clientThread.invokeLater(alerts::testAlert));
		JButton sound = button("Sound", "The task done sound on its own.");
		sound.addActionListener(e -> sounds.play(SoundPlayer.Sound.TASK_DONE, config.soundVolume()));
		row.add(done);
		row.add(sup);
		row.add(level);
		row.add(alert);
		row.add(sound);
		p.add(row);
		return p;
	}

	// ================================================================ the Loot tab

	private List<Component> lootPage()
	{
		List<Component> page = new ArrayList<>();
		TaskHistory.LootSummary sum = history.lootSummary();
		lootLevelKnown = sum.getSlayerXp() >= 0;
		page.add(title("Slayer level"));
		page.add(levelCard(sum));
		TaskHistory.WeekSummary week = history.week();
		page.add(gap(10));
		page.add(title("This week", week.getTasks() > 0 ? PanelText.plural(week.getTasks(), "task") : null,
			week.getTasks() > 0 ? "Tasks finished in the last seven days, " + TaskHistory.percentChange(week.getTasks(), week.getPrevTasks()) + " on the seven before." : null));
		page.add(weekCard(week, sum.getNames()));
		if (tracker.hasTask())
		{
			TaskRecord rec = tracker.getRecord();
			page.add(gap(10));
			page.add(title("This task", rec != null ? rec.title() : PanelText.cap(tracker.getTaskName()), null));
			page.add(thisTaskCard(sum.getNames()));
		}
		if (sum.isSinceKnown())
		{
			page.add(gap(10));
			page.add(title("This level", sum.getSinceAt() > 0 ? "since " + when(sum.getSinceAt()) : null, null));
			page.add(thisLevelCard(sum));
		}
		List<TaskHistory.LevelRecord> levels = sum.getSlayerLevels();
		if (!levels.isEmpty())
		{
			page.add(gap(10));
			page.add(title("Levels", levels.size() + " reached", "Slayer levels gained since the plugin began to count."));
			int i = 0;
			for (; i < levels.size() && i < FULL_LEVEL_CARDS; i++)
			{
				page.add(levelRecordCard(levels.get(i), sum.getNames()));
				page.add(gap(4));
			}
			if (i < levels.size())
			{
				int end = Math.min(levels.size(), i + olderLevelsShown);
				for (; i < end; i++)
				{
					TaskHistory.LevelRecord r = levels.get(i);
					page.add(openedLevels.contains(r.at) ? levelRecordCard(r, sum.getNames()) : compactLevelRow(r));
					page.add(gap(3));
				}
				if (i < levels.size())
				{
					JPanel row = new Row(new GridLayout(1, 2, 4, 0));
					JButton more = button("Show 10 more", null);
					more.addActionListener(e ->
					{
						olderLevelsShown += 10;
						rebuildLoot(true);
					});
					JButton all = button("Show all " + levels.size(), null);
					all.addActionListener(e ->
					{
						olderLevelsShown = levels.size();
						rebuildLoot(true);
					});
					row.add(more);
					row.add(all);
					page.add(row);
				}
			}
		}
		List<TaskStats> monsters = history.all();
		TaskStats curStats = history.snapshot();
		if (curStats != null)
		{
			monsters.removeIf(t -> t.getKey() != null && t.getKey().equals(curStats.getKey()));
			monsters.add(curStats);
		}
		monsters.removeIf(t -> t.getKills() <= 0);
		monsters.sort((a, b) -> Long.compare(b.getKills(), a.getKills()));
		if (!monsters.isEmpty())
		{
			page.add(gap(10));
			page.add(title("Monsters", Integer.toString(monsters.size()), "Every task you have history for, most kills first."));
			int shown = 0;
			for (TaskStats t : monsters)
			{
				if (shown == 25)
				{
					page.add(wrap((monsters.size() - 25) + " more with fewer kills", DIM));
					break;
				}
				page.add(openedMonsters.contains(t.getKey()) ? monsterCard(t, sum.getNames()) : monsterRow(t));
				page.add(gap(3));
				shown++;
			}
		}
		page.add(gap(10));
		page.add(title("All time"));
		page.add(allTimeCard(sum));
		return page;
	}

	/** The level, the xp to the next one as a bar, and the total. Past 99 the virtual level and the way to 200m; at 200m only that. */
	private JPanel levelCard(TaskHistory.LootSummary sum)
	{
		JPanel p = card(false);
		int xp = sum.getSlayerXp();
		if (xp < 0)
		{
			p.add(label("Log in to see your level", small(), DIM));
			return p;
		}
		int level = Experience.getLevelForXp(xp);
		boolean maxed = xp >= Experience.MAX_SKILL_XP;
		boolean virtual = level > Experience.MAX_REAL_LEVEL;
		JPanel head = new Row(new FlowLayout(FlowLayout.LEFT, 0, 0));
		head.add(label(Integer.toString(Math.min(Experience.MAX_REAL_LEVEL, level)), bold().deriveFont(24f), Color.WHITE));
		if (maxed || virtual)
		{
			JLabel note = label(maxed ? "200m xp" : "virtual " + level, small(), maxed ? GOLD : DIM);
			note.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 0));
			head.add(note);
		}
		p.add(head);
		if (maxed)
		{
			return p;
		}
		int base = Experience.getXpForLevel(level);
		boolean last = level >= Experience.MAX_VIRT_LEVEL;
		int target = last ? Experience.MAX_SKILL_XP : Experience.getXpForLevel(level + 1);
		double k = (xp - base) / (double) Math.max(1, target - base);
		p.add(gap(4));
		p.add(tip(progress(1000, (int) Math.round(Math.max(0, Math.min(1, k)) * 1000), PanelText.gp(target - xp) + " xp to " + (last ? "200m" : Integer.toString(level + 1)), PROGRESS),
			PanelText.gp(xp - base) + " of " + PanelText.gp(target - base) + " xp into level " + level + "."));
		p.add(gap(4));
		p.add(wrap(String.format("%,d", xp) + " xp" + (virtual ? ", " + PanelText.gp(Experience.MAX_SKILL_XP - xp) + " to 200m" : ""), DIM));
		return p;
	}

	/**
	 * The stored name of an item, else one resolved earlier. When neither exists the client thread
	 * is asked once and the tab is drawn again when it answers: the game's item cache must never be
	 * read from this thread.
	 */
	private String itemName(int itemId, Map<Integer, String> names)
	{
		String name = names.get(itemId);
		if (name == null)
		{
			name = resolvedNames.get(itemId);
		}
		if (name != null)
		{
			return name;
		}
		String placeholder = "Item " + itemId;
		if (resolvedNames.putIfAbsent(itemId, placeholder) == null)
		{
			clientThread.invokeLater(() ->
			{
				try
				{
					String found = itemManager.getItemComposition(itemId).getName();
					if (found != null && !found.isEmpty() && !"null".equalsIgnoreCase(found))
					{
						resolvedNames.put(itemId, found);
						SwingUtilities.invokeLater(() -> rebuildLoot(true));
					}
				}
				catch (RuntimeException e)
				{
					// the placeholder stays
				}
			});
		}
		return placeholder;
	}

	/** Seven days of slaying: the totals with their change on the seven before under each, kills per day, the best drop. */
	private JPanel weekCard(TaskHistory.WeekSummary w, Map<Integer, String> names)
	{
		JPanel p = card(false);
		if (w.getKills() == 0 && w.getTasks() == 0)
		{
			p.add(label("No kills in seven days", small(), DIM));
			return p;
		}
		String change = "Against the seven days before.";
		List<Cell> cells = new ArrayList<>();
		cells.add(new Cell("kills", PanelText.count(w.getKills())).note(TaskHistory.percentChange(w.getKills(), w.getPrevKills())).tip(change));
		cells.add(new Cell("time", PanelText.time(w.getActiveMs())).note(TaskHistory.percentChange(w.getActiveMs(), w.getPrevActiveMs())).tip(change));
		cells.add(new Cell("xp", PanelText.gp(w.getXp())).note(TaskHistory.percentChange(w.getXp(), w.getPrevXp())).tip(change));
		cells.add(new Cell("loot", PanelText.gp(w.getLoot())).note(TaskHistory.percentChange(w.getLoot(), w.getPrevLoot())).tip(change));
		p.add(tiles(cells));
		p.add(gap(6));
		p.add(dayBars(w.getKillsPerDay(), w.getDayLabels(), w.getTodayIndex()));
		if (w.getBestItemId() >= 0 && w.getBestValue() > 0)
		{
			p.add(gap(6));
			JPanel row = new Row(new BorderLayout(6, 0));
			row.add(sprite(w.getBestItemId(), 1, false), BorderLayout.WEST);
			JPanel text = column();
			text.add(gap(3));
			text.add(caption("Best drop", DIM));
			text.add(wrap(itemName(w.getBestItemId(), names) + ", " + PanelText.gp(w.getBestValue()), Color.WHITE));
			row.add(text, BorderLayout.CENTER);
			p.add(row);
		}
		return p;
	}

	/** Seven bars, one per day, today in the accent colour. */
	private static JComponent dayBars(long[] values, String[] labels, int todayIndex)
	{
		StringBuilder tip = new StringBuilder();
		for (int i = 0; i < values.length; i++)
		{
			tip.append(i > 0 ? ", " : "").append(labels[i] == null ? "?" : labels[i]).append(' ').append(values[i]);
		}
		JComponent c = new JComponent()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				Graphics2D g2 = (Graphics2D) g;
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				int n = values.length;
				int w = getWidth();
				int h = getHeight();
				int labelH = 12;
				int gapPx = 4;
				int bw = Math.max(4, (w - gapPx * (n - 1)) / n);
				long max = 1;
				for (long v : values)
				{
					max = Math.max(max, v);
				}
				g2.setFont(small());
				for (int i = 0; i < n; i++)
				{
					int x = i * (bw + gapPx);
					int bh = Math.max(2, (int) Math.round((h - labelH - 4) * (values[i] / (double) max)));
					g2.setColor(values[i] <= 0 ? TAG_BG : i == todayIndex ? ACCENT : QUIET_BAR);
					g2.fillRoundRect(x, h - labelH - 2 - bh, bw, bh, 3, 3);
					g2.setColor(i == todayIndex ? Color.WHITE : DIM);
					String s = labels[i] == null ? "" : labels[i];
					g2.drawString(s, x + (bw - g2.getFontMetrics().stringWidth(s)) / 2, h - 1);
				}
			}
		};
		c.setOpaque(false);
		c.setPreferredSize(new Dimension(WRAP, 52));
		c.setMaximumSize(new Dimension(Integer.MAX_VALUE, 52));
		c.setAlignmentX(LEFT_ALIGNMENT);
		c.setToolTipText("Kills per day: " + tip);
		return c;
	}

	/** The current assignment: kills, time, loot and what was left, how dry each rare drop is, then the drops. */
	private JPanel thisTaskCard(Map<Integer, String> names)
	{
		JPanel p = card(false);
		p.add(lootTiles(history.getAssignmentKills(), history.getAssignmentMs(), history.getAssignmentGp(), history.getAssignmentMissedValue()));
		List<TaskHistory.DryOdds> odds = history.dryOdds(8, 1.0 / 16);
		if (!odds.isEmpty())
		{
			p.add(gap(6));
			p.add(oddsRow(caption("Dry odds", DIM), caption("Kills", DIM), caption("Chance", DIM),
				"Kills since the drop last came, or all of them when it never has, and the chance of at least one by now at the wiki rate."));
			p.add(gap(2));
			for (TaskHistory.DryOdds o : odds)
			{
				double by = o.chanceByNow();
				p.add(oddsRow(wrap(o.getName(), Color.WHITE), label(PanelText.count(o.getKillsSince()), small(), DIM), label(Math.round(by * 100) + "%", small(), by >= 0.9 ? WARN : Color.WHITE),
					PanelText.dryWhy(o.getRarity(), o.getSeen(), o.getKillsSince())));
			}
		}
		drops(p, history.topLoot(15), history.topMissed(10), names, "Picked up", "Missed");
		return p;
	}

	/** A rare drop and its two numbers in columns that line up down the list. */
	private static JComponent oddsRow(JComponent name, JLabel kills, JLabel chance, String tip)
	{
		JPanel row = new Row(new BorderLayout(6, 0));
		row.add(name, BorderLayout.CENTER);
		JPanel east = new JPanel(new BorderLayout());
		east.setOpaque(false);
		JPanel numbers = new JPanel(new GridLayout(1, 2, 6, 0));
		numbers.setOpaque(false);
		numbers.setPreferredSize(new Dimension(94, Math.max(kills.getPreferredSize().height, chance.getPreferredSize().height)));
		kills.setHorizontalAlignment(SwingConstants.RIGHT);
		chance.setHorizontalAlignment(SwingConstants.RIGHT);
		numbers.add(kills);
		numbers.add(chance);
		east.add(numbers, BorderLayout.NORTH);
		row.add(east, BorderLayout.EAST);
		return tip(row, tip);
	}

	/** Since the last Slayer level: kills, time, loot and the drops. */
	private JPanel thisLevelCard(TaskHistory.LootSummary sum)
	{
		JPanel p = card(false);
		p.add(lootTiles(sum.getSinceKills(), sum.getSinceMs(), sum.getSinceValue(), sum.getSinceMissedValue()));
		drops(p, sum.getSinceItems(), sum.getSinceMissed(), sum.getNames(), "Picked up", "Missed");
		return p;
	}

	private JPanel allTimeCard(TaskHistory.LootSummary sum)
	{
		JPanel p = card(false);
		p.add(lootTiles(sum.getLifeKills(), sum.getLifeMs(), sum.getLifeValue(), sum.getLifeMissedValue()));
		drops(p, sum.getRecentItems(), sum.getRecentMissed(), sum.getNames(), "Recent drops", "Recently missed");
		return p;
	}

	/** One Slayer level reached: when, then what the way to it took and gave. */
	private JPanel levelRecordCard(TaskHistory.LevelRecord r, Map<Integer, String> names)
	{
		JPanel p = card(false);
		JPanel head = new Row(new BorderLayout(6, 0));
		head.add(label(levelName(r), bold(), Color.WHITE), BorderLayout.WEST);
		JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		east.setOpaque(false);
		east.add(label(when(r.at), small(), DIM));
		if (openedLevels.contains(r.at))
		{
			JButton hide = button("Hide", null);
			hide.addActionListener(e ->
			{
				openedLevels.remove(r.at);
				rebuildLoot(true);
			});
			east.add(hide);
		}
		head.add(east, BorderLayout.EAST);
		p.add(head);
		if (r.kills == 0 && r.activeMs == 0 && r.lootValue == 0 && (r.items == null || r.items.isEmpty()))
		{
			p.add(label("Counting began here", small(), DIM));
			return p;
		}
		p.add(gap(4));
		p.add(lootTiles(r.kills, r.activeMs, r.lootValue, r.missedValue));
		List<TaskHistory.LootItem> items = toItems(r.items);
		List<TaskHistory.LootItem> left = toItems(r.missed);
		if (!items.isEmpty() || !left.isEmpty())
		{
			drops(p, items, left, names, "Picked up", "Missed");
		}
		return p;
	}

	/** One older level as a single line, with a button that opens it into the full card. */
	private JPanel compactLevelRow(TaskHistory.LevelRecord r)
	{
		JButton open = button("View", null);
		open.addActionListener(e ->
		{
			openedLevels.add(r.at);
			rebuildLoot(true);
		});
		List<JLabel> name = new ArrayList<>();
		name.add(label(levelName(r), bold(), Color.WHITE));
		JLabel date = label(when(r.at), small(), DIM);
		date.setBorder(BorderFactory.createEmptyBorder(3, 2, 0, 0));
		name.add(date);
		return listRow(words(name, false), PanelText.totals(r.kills, r.activeMs, r.lootValue), open,
			r.missedValue > 0 ? PanelText.gp(r.missedValue) + " gp left on the floor." : null);
	}

	/** One monster as a single line, with a button that opens its page. */
	private JPanel monsterRow(TaskStats t)
	{
		JButton open = button("View", null);
		open.addActionListener(e ->
		{
			openedMonsters.add(t.getKey());
			rebuildLoot(true);
		});
		return listRow(taskIcon(t), wrap(t.getName() == null ? t.getKey() : t.getName(), Color.WHITE, bold()), PanelText.totals(t.getKills(), t.getActiveMs(), t.getLootGp()), open,
			PanelText.gp(t.getSlayerXp()) + " Slayer xp" + (t.getSuperiors() > 0 ? ", " + PanelText.plural(t.getSuperiors(), "superior") : "") + ".");
	}

	/** A card of two lines, a name and its totals, with a button at the right end of the first. */
	private static JPanel listRow(JComponent name, String totals, JButton button, String tip)
	{
		return listRow(null, name, totals, button, tip);
	}

	/** As above, with an icon at the left of both lines. */
	private static JPanel listRow(JLabel icon, JComponent name, String totals, JButton button, String tip)
	{
		JPanel p = card(false);
		JPanel head = new Row(new BorderLayout(6, 0));
		head.add(name, BorderLayout.CENTER);
		JPanel east = new JPanel(new BorderLayout());
		east.setOpaque(false);
		east.add(button, BorderLayout.NORTH);
		head.add(east, BorderLayout.EAST);
		if (icon == null)
		{
			p.add(head);
			p.add(wrap(totals, DIM));
		}
		else
		{
			JPanel text = column();
			text.add(head);
			text.add(wrap(totals, DIM));
			p.add(iconed(icon, text));
		}
		return tip(p, tip);
	}

	private static final int ROW_ICON_W = 27;
	private static final int ROW_ICON_H = 24;

	/** A task's icon at list size; an empty box of the same size when it has none, so the names stay in line. */
	private JLabel taskIcon(TaskStats t)
	{
		JLabel label = new JLabel();
		Dimension size = new Dimension(ROW_ICON_W, ROW_ICON_H);
		label.setPreferredSize(size);
		label.setMinimumSize(size);
		label.setVerticalAlignment(SwingConstants.TOP);
		TaskRecord rec = t.getKey() == null ? null : dataset.byKey(t.getKey());
		if (rec == null && t.getName() != null)
		{
			rec = dataset.find(t.getName());
		}
		if (rec == null || rec.getIconItemId() == null)
		{
			return label;
		}
		try
		{
			AsyncBufferedImage img = itemManager.getImage(rec.getIconItemId(), 1, false);
			if (img != null)
			{
				Runnable set = () -> label.setIcon(new ImageIcon(ImageUtil.resizeImage(img, ROW_ICON_W, ROW_ICON_H)));
				set.run();
				// the sprite is drawn on the client thread a moment later
				img.onLoaded(() -> SwingUtilities.invokeLater(set));
			}
		}
		catch (RuntimeException ignored)
		{
			// no sprite
		}
		return label;
	}

	/** A piece with an icon at its left. */
	private static JPanel iconed(JLabel icon, JComponent body)
	{
		JPanel row = new Row(new BorderLayout(6, 0));
		row.add(icon, BorderLayout.WEST);
		row.add(body, BorderLayout.CENTER);
		return row;
	}

	/** Your own page for one monster: lifetime numbers, rates, best run, spots, best drops. */
	private JPanel monsterCard(TaskStats t, Map<Integer, String> names)
	{
		JPanel p = card(true);
		JPanel head = new Row(new BorderLayout(6, 0));
		head.add(wrap(t.getName() == null ? t.getKey() : t.getName(), Color.WHITE, bold()), BorderLayout.CENTER);
		JButton hide = button("Hide", null);
		hide.addActionListener(e ->
		{
			openedMonsters.remove(t.getKey());
			rebuildLoot(true);
		});
		JPanel east = new JPanel(new BorderLayout());
		east.setOpaque(false);
		east.add(hide, BorderLayout.NORTH);
		head.add(east, BorderLayout.EAST);
		p.add(head);
		p.add(gap(4));
		List<Cell> cells = new ArrayList<>();
		cells.add(new Cell("kills", PanelText.count(t.getKills())));
		cells.add(new Cell("time", PanelText.time(t.getActiveMs())));
		cells.add(new Cell("xp", PanelText.gp(t.getSlayerXp())));
		cells.add(new Cell("loot", PanelText.gp(t.getLootGp())).tip("Value of what you picked up."));
		p.add(tiles(cells));
		p.add(gap(4));
		if (t.hasRate())
		{
			p.add(kv("Rates", PanelText.rates(t.killsPerHour(), t.xpPerHour(), t.gpPerHour()), Color.WHITE));
		}
		p.add(kv("Tasks", t.getTasksFinished() + (t.getPointSamples() > 0 ? ", +" + Math.round(t.avgPoints()) + " points each" : "") + (t.getSkips() > 0 ? ", " + t.getSkips() + " skipped" : ""), DIM));
		if (t.getBestKph() > 0)
		{
			long slack = t.getBestIdleMs() + t.getBestAwayMs();
			p.add(kv("Best run", PanelText.rate(t.getBestKph()) + (slack >= 60_000L ? ", " + TaskTracker.formatDuration(slack) + " idle or away" : ""), DIM));
		}
		if (t.getCannonKph() > 0 && t.getPlainKph() > 0)
		{
			p.add(kv("Cannon", PanelText.rate(t.getCannonKph()) + ", " + PanelText.rate(t.getPlainKph()) + " without", DIM));
		}
		if (t.getSuperiors() > 0)
		{
			p.add(kv("Superiors", Integer.toString(t.getSuperiors()), DIM));
		}
		if (t.getDrops() != null && !t.getDrops().isEmpty())
		{
			List<String> bits = new ArrayList<>();
			for (Map.Entry<String, long[]> e : t.getDrops().entrySet())
			{
				long[] m = e.getValue();
				if (m != null && m.length >= 3 && m[0] > 0)
				{
					bits.add(e.getKey() + " x" + m[0] + (m[2] > 0 ? ", " + when(m[2]) : ""));
				}
			}
			if (!bits.isEmpty())
			{
				p.add(kv("Rare drops", String.join("; ", bits), DIM));
			}
		}
		if (t.getSpots() != null && !t.getSpots().isEmpty())
		{
			p.add(gap(6));
			p.add(caption("Spots", DIM));
			p.add(gap(2));
			for (Map.Entry<String, TaskStats.SpotStats> e : t.getSpots().entrySet())
			{
				TaskStats.SpotStats sp = e.getValue();
				p.add(wrap(e.getKey(), Color.WHITE));
				p.add(wrap(PanelText.kills(sp.kills) + (sp.hasRate() ? ", " + PanelText.rate(sp.killsPerHour()) + ", " + PanelText.gp(Math.round(sp.gpPerHour())) + " gp/h" : ""), DIM));
				p.add(gap(2));
			}
		}
		List<TaskHistory.LootItem> drops = history.lootForTask(t.getKey(), 10);
		if (!drops.isEmpty())
		{
			p.add(gap(6));
			p.add(caption("Best drops", DIM));
			p.add(gap(3));
			p.add(itemGrid(drops, names, false));
		}
		return p;
	}

	private static String levelName(TaskHistory.LevelRecord r)
	{
		return r.level > Experience.MAX_REAL_LEVEL ? "Virtual " + r.level : "Level " + r.level;
	}

	private static List<TaskHistory.LootItem> toItems(List<long[]> raw)
	{
		List<TaskHistory.LootItem> items = new ArrayList<>();
		if (raw == null)
		{
			return items;
		}
		for (long[] it : raw)
		{
			if (it != null && it.length == 3)
			{
				items.add(new TaskHistory.LootItem((int) it[0], it[1], it[2]));
			}
		}
		return items;
	}

	/** The four numbers every loot card opens with. */
	private static JPanel lootTiles(long kills, long activeMs, long loot, long missed)
	{
		List<Cell> cells = new ArrayList<>();
		cells.add(new Cell("kills", PanelText.count(kills)));
		cells.add(new Cell("time", PanelText.time(activeMs)).tip("Time spent killing. Breaks are not counted."));
		cells.add(new Cell("loot", PanelText.gp(loot)).tip("Value of what you picked up."));
		cells.add(new Cell("missed", PanelText.gp(missed)).tip("Value of your drops left on the floor."));
		return tiles(cells);
	}

	/** The picked-up drops and the missed ones as two grids, or one line when there are neither. */
	private void drops(JPanel p, List<TaskHistory.LootItem> picked, List<TaskHistory.LootItem> left, Map<Integer, String> names, String pickedTitle, String leftTitle)
	{
		p.add(gap(6));
		if (picked.isEmpty() && left.isEmpty())
		{
			p.add(label("No drops yet", small(), DIM));
			return;
		}
		if (!picked.isEmpty())
		{
			p.add(caption(pickedTitle, DIM));
			p.add(gap(3));
			p.add(itemGrid(picked, names, false));
		}
		if (!left.isEmpty())
		{
			if (!picked.isEmpty())
			{
				p.add(gap(6));
			}
			p.add(caption(leftTitle, MISSED));
			p.add(gap(3));
			p.add(itemGrid(left, names, true));
		}
	}

	/** Item sprites with their stack size, the value under each, five to a row. */
	private JPanel itemGrid(List<TaskHistory.LootItem> items, Map<Integer, String> names, boolean leftBehind)
	{
		JPanel g = new Row(new GridLayout(0, 5, 2, 4));
		for (TaskHistory.LootItem li : items)
		{
			JPanel cell = new JPanel();
			cell.setLayout(new BoxLayout(cell, BoxLayout.Y_AXIS));
			cell.setOpaque(false);
			int q = (int) Math.min(li.getQuantity(), Integer.MAX_VALUE);
			JLabel ic = sprite(li.getId(), q, q > 1);
			ic.setAlignmentX(CENTER_ALIGNMENT);
			ic.setHorizontalAlignment(SwingConstants.CENTER);
			JLabel v = new JLabel(PanelText.gp(li.getValue()), SwingConstants.CENTER);
			v.setFont(small());
			v.setForeground(leftBehind ? MISSED : GOLD);
			v.setAlignmentX(CENTER_ALIGNMENT);
			String name = names.get(li.getId());
			cell.add(ic);
			cell.add(v);
			tip(cell, (name == null ? "Item " + li.getId() : name) + (li.getQuantity() > 1 ? " x " + String.format("%,d", li.getQuantity()) : "") + ", " + String.format("%,d", li.getValue()) + " gp" + (leftBehind ? ", left on the floor" : ""));
			g.add(cell);
		}
		return g;
	}

	/** An item's sprite as a label; empty when the client has none to give. */
	private JLabel sprite(int itemId, int quantity, boolean stackable)
	{
		JLabel label = new JLabel();
		try
		{
			AsyncBufferedImage img = itemManager.getImage(itemId, quantity, stackable);
			if (img != null)
			{
				img.addTo(label);
			}
		}
		catch (RuntimeException ignored)
		{
			// no sprite
		}
		return label;
	}

	/** "today 14:02", "yesterday 09:10" or "12 Oct". */
	private static String when(long at)
	{
		if (at <= 0)
		{
			return "";
		}
		ZoneId zone = ZoneId.systemDefault();
		LocalDate day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate();
		LocalDate today = LocalDate.now(zone);
		String time = Instant.ofEpochMilli(at).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"));
		if (day.equals(today))
		{
			return "today " + time;
		}
		if (day.equals(today.minusDays(1)))
		{
			return "yesterday " + time;
		}
		return Instant.ofEpochMilli(at).atZone(zone).format(DateTimeFormatter.ofPattern("d MMM"));
	}

	// ================================================================ pieces

	private static Font small()
	{
		return FontManager.getRunescapeSmallFont();
	}

	private static Font bold()
	{
		return FontManager.getRunescapeBoldFont();
	}

	/** A panel that lies left in its column, as wide as the column and no taller than it needs. Its layout may depend on its width, so a new width asks for another pass. */
	private static class Row extends JPanel
	{
		Row(LayoutManager layout)
		{
			super(layout);
			setOpaque(false);
			setAlignmentX(LEFT_ALIGNMENT);
		}

		@Override
		public Dimension getMaximumSize()
		{
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}

		@Override
		public void setBounds(int x, int y, int width, int height)
		{
			boolean reflow = width != getWidth() && (getLayout() instanceof Flow || getLayout() instanceof Ends);
			super.setBounds(x, y, width, height);
			if (reflow)
			{
				revalidate();
			}
		}
	}

	private static JPanel column()
	{
		JPanel p = new Row(null);
		p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
		return p;
	}

	private static JPanel card(boolean chosen)
	{
		JPanel p = new JPanel();
		p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
		p.setBackground(chosen ? CARD_CHOSEN : CARD);
		p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, chosen ? ACCENT : CARD), BorderFactory.createEmptyBorder(7, 8, 7, 8)));
		p.setAlignmentX(LEFT_ALIGNMENT);
		p.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
		return p;
	}

	private static JComponent title(String text)
	{
		return title(text, null, null);
	}

	/** A section title, with a quiet note at the other end of the line and a tooltip when there is more to say. */
	private static JComponent title(String text, String note, String tip)
	{
		JPanel row = new Row(new Ends(6));
		row.setBorder(BorderFactory.createEmptyBorder(2, 2, 4, 2));
		row.add(label(text.toUpperCase(), small(), ACCENT));
		if (note != null && !note.isEmpty())
		{
			row.add(label(note, small(), DIM));
		}
		return tip(row, tip);
	}

	/** A small heading inside a card. */
	private static JLabel caption(String text, Color color)
	{
		return label(text.toUpperCase(), small(), color);
	}

	private static JLabel label(String text, Font font, Color color)
	{
		JLabel l = new JLabel(text);
		l.setFont(font);
		l.setForeground(color);
		l.setAlignmentX(LEFT_ALIGNMENT);
		return l;
	}

	private static JComponent wrap(String text, Color color)
	{
		return wrap(text, color, small());
	}

	/** Text that wraps to whatever width the layout gives it; no measuring, so it can never clip. */
	private static JComponent wrap(String text, Color color, Font font)
	{
		JTextArea a = new JTextArea(text == null ? "" : text);
		a.setLineWrap(true);
		a.setWrapStyleWord(true);
		a.setEditable(false);
		a.setFocusable(false);
		a.setOpaque(false);
		a.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
		a.setFont(font);
		a.setForeground(color);
		a.setAlignmentX(LEFT_ALIGNMENT);
		a.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
		return a;
	}

	/** Puts one tooltip on a piece and on everything inside it that has none, so it shows wherever the mouse rests. */
	private static <T extends JComponent> T tip(T c, String text)
	{
		String shown = PanelText.tooltip(text);
		if (shown == null)
		{
			return c;
		}
		if (c.getToolTipText() == null)
		{
			c.setToolTipText(shown);
		}
		for (Component k : c.getComponents())
		{
			if (k instanceof JComponent)
			{
				tip((JComponent) k, shown);
			}
		}
		return c;
	}

	/** One number on a tile: the value, the word under it, and when asked a quiet line below and a tooltip. */
	private static final class Cell
	{
		private final String key;
		private final String value;
		private String note;
		private String tip;

		Cell(String key, String value)
		{
			this.key = key;
			this.value = value;
		}

		Cell note(String text)
		{
			note = text;
			return this;
		}

		Cell tip(String text)
		{
			tip = text;
			return this;
		}
	}

	/** A row of small tiles: big value, tiny label under it. */
	private static JPanel tiles(List<Cell> cells)
	{
		JPanel g = new Row(new TileLayout(4));
		for (Cell c : cells)
		{
			JPanel t = new JPanel();
			t.setLayout(new BoxLayout(t, BoxLayout.Y_AXIS));
			t.setBackground(TILE_BG);
			t.setBorder(BorderFactory.createEmptyBorder(3, 2, 3, 2));
			t.add(centred(c.value, bold(), Color.WHITE));
			t.add(centred(c.key.toUpperCase(), small(), DIM));
			if (c.note != null)
			{
				t.add(centred(c.note, small(), DIM));
			}
			g.add(tip(t, c.tip));
		}
		return g;
	}

	private static JLabel centred(String text, Font font, Color color)
	{
		JLabel l = new JLabel(text, SwingConstants.CENTER);
		l.setFont(font);
		l.setForeground(color);
		l.setAlignmentX(CENTER_ALIGNMENT);
		return l;
	}

	private static JComponent kv(String k, String v, Color c)
	{
		return kv(k, v, c, null);
	}

	/** Dim label in a fixed column, value beside it, so rows line up. */
	private static JComponent kv(String k, String v, Color c, String tip)
	{
		JPanel row = new Row(new BorderLayout(6, 0));
		JLabel key = label(k, small(), DIM);
		key.setPreferredSize(new Dimension(Math.max(KEY_WIDTH, key.getPreferredSize().width), 16));
		key.setVerticalAlignment(SwingConstants.TOP);
		row.add(key, BorderLayout.WEST);
		row.add(wrap(v, c), BorderLayout.CENTER);
		return tip(row, tip);
	}

	/** A coloured dot and what it is about; the colour is the state, the tooltip the reason. */
	private static JComponent dotRow(Color c, String text, String tip)
	{
		JPanel row = new Row(new BorderLayout(6, 0));
		JLabel d = new JLabel(new Dot(c));
		d.setVerticalAlignment(SwingConstants.TOP);
		d.setBorder(BorderFactory.createEmptyBorder(3, 0, 1, 0));
		row.add(d, BorderLayout.WEST);
		row.add(wrap(text, Color.WHITE), BorderLayout.CENTER);
		return tip(row, tip);
	}

	/** A name that wraps and a quiet word at the right end of its first line. A long word goes under the name instead of squeezing it. */
	private static JPanel pair(String left, Color leftColor, String right, Color rightColor)
	{
		JComponent name = wrap(left, leftColor);
		if (right == null || right.isEmpty())
		{
			JPanel row = new Row(new BorderLayout());
			row.add(name, BorderLayout.CENTER);
			return row;
		}
		JLabel word = label(right, small(), rightColor);
		if (word.getPreferredSize().width > WRAP / 2)
		{
			JPanel row = column();
			row.add(name);
			row.add(word);
			return row;
		}
		JPanel row = new Row(new BorderLayout(6, 0));
		word.setVerticalAlignment(SwingConstants.TOP);
		row.add(name, BorderLayout.CENTER);
		row.add(word, BorderLayout.EAST);
		return row;
	}

	private static JPanel words(List<JLabel> words)
	{
		return words(words, true);
	}

	/** Words on one quiet line, with commas between when asked, wrapping as one sentence would. Each keeps its own colour and tooltip. */
	private static JPanel words(List<JLabel> words, boolean commas)
	{
		JPanel row = new Row(new Flow(4, 0));
		for (int i = 0; i < words.size(); i++)
		{
			JLabel w = words.get(i);
			if (commas && i < words.size() - 1)
			{
				w.setText(w.getText() + ",");
			}
			row.add(w);
		}
		return row;
	}

	/** The one thing to do now: accent bar, bold text. */
	private static JPanel callout(String text)
	{
		JPanel c = new JPanel();
		c.setLayout(new BoxLayout(c, BoxLayout.Y_AXIS));
		c.setBackground(CARD_CHOSEN);
		c.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, ACCENT), BorderFactory.createEmptyBorder(5, 8, 6, 8)));
		c.setAlignmentX(LEFT_ALIGNMENT);
		c.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
		c.add(wrap(text, Color.WHITE, bold()));
		return c;
	}

	/** A bar with its text on it. */
	private static JProgressBar progress(int max, int value, String text, Color color)
	{
		JProgressBar bar = new JProgressBar(0, max);
		bar.setValue(value);
		bar.setStringPainted(true);
		bar.setString(text);
		bar.setFont(small());
		bar.setForeground(color);
		bar.setBackground(TRACK);
		bar.setBorder(BorderFactory.createEmptyBorder());
		bar.setPreferredSize(new Dimension(WRAP, 18));
		bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 18));
		bar.setAlignmentX(LEFT_ALIGNMENT);
		return bar;
	}

	/** A three pixel bar: how far the supplies reach against the kills left. */
	private static JComponent miniBar(double ratio, Color c)
	{
		JProgressBar b = new JProgressBar(0, 1000);
		b.setValue((int) Math.round(Math.max(0, Math.min(1, ratio)) * 1000));
		b.setStringPainted(false);
		b.setBorderPainted(false);
		b.setForeground(c);
		b.setBackground(TRACK);
		b.setBorder(BorderFactory.createEmptyBorder());
		b.setPreferredSize(new Dimension(WRAP, 3));
		b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 3));
		b.setAlignmentX(LEFT_ALIGNMENT);
		return b;
	}

	/** The one boxed word left on the panel: the slaying badge. */
	private static JLabel tag(String text, Color color)
	{
		JLabel l = label(text, small(), color);
		l.setOpaque(true);
		l.setBackground(TAG_BG);
		l.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(color.darker()), BorderFactory.createEmptyBorder(0, 4, 0, 4)));
		return l;
	}

	private static JButton button(String text, String tip)
	{
		JButton b = new JButton(text);
		b.setFont(small());
		b.setFocusPainted(false);
		b.setMargin(new Insets(2, 8, 2, 8));
		b.setBackground(TAG_BG);
		b.setForeground(Color.WHITE);
		b.setAlignmentX(LEFT_ALIGNMENT);
		b.setToolTipText(PanelText.tooltip(tip));
		return b;
	}

	private static Component gap(int h)
	{
		return Box.createRigidArea(new Dimension(0, h));
	}

	/** A filter word on a pill: dim when off, the accent and its outline when on. */
	private static final class Chip extends JToggleButton
	{
		Chip(String text, boolean on)
		{
			super(text, on);
			setFont(small());
			setFocusPainted(false);
			setContentAreaFilled(false);
			setOpaque(false);
			setRolloverEnabled(true);
			setBorder(BorderFactory.createEmptyBorder(2, 7, 2, 7));
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		}

		@Override
		public void updateUI()
		{
			// the theme paints a selected toggle in its own colours; the plain one leaves them to this class
			setUI(new BasicToggleButtonUI());
		}

		@Override
		public Color getForeground()
		{
			return isSelected() ? ACCENT : DIM;
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setColor(getModel().isRollover() ? TAG_HOVER : TAG_BG);
			g2.fillRoundRect(0, 0, getWidth(), getHeight(), 6, 6);
			if (isSelected())
			{
				g2.setColor(ACCENT);
				g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 6, 6);
			}
			g2.dispose();
			super.paintComponent(g);
		}
	}

	/** A switch for something the plugin does by itself: a small box, filled with the accent when on, and its name. */
	private static final class Check extends JToggleButton
	{
		Check(String text, boolean on)
		{
			super(text, on);
			setFont(small());
			setFocusPainted(false);
			setContentAreaFilled(false);
			setOpaque(false);
			setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 2));
			setIconTextGap(4);
			setIcon(new CheckBox(false));
			setSelectedIcon(new CheckBox(true));
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		}

		@Override
		public void updateUI()
		{
			setUI(new BasicToggleButtonUI());
		}

		@Override
		public Color getForeground()
		{
			return isSelected() ? Color.WHITE : DIM;
		}
	}

	/** The nine pixel box of a Check. */
	private static final class CheckBox implements Icon
	{
		private final boolean on;

		CheckBox(boolean on)
		{
			this.on = on;
		}

		@Override
		public void paintIcon(Component c, Graphics g, int x, int y)
		{
			g.setColor(on ? ACCENT : DIM);
			g.drawRect(x, y, 8, 8);
			if (on)
			{
				g.fillRect(x + 2, y + 2, 5, 5);
			}
		}

		@Override
		public int getIconWidth()
		{
			return 9;
		}

		@Override
		public int getIconHeight()
		{
			return 9;
		}
	}

	/** An eight pixel filled circle. */
	private static final class Dot implements Icon
	{
		private final Color color;

		Dot(Color color)
		{
			this.color = color;
		}

		@Override
		public void paintIcon(Component c, Graphics g, int x, int y)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setColor(color);
			g2.fillOval(x, y, 8, 8);
			g2.dispose();
		}

		@Override
		public int getIconWidth()
		{
			return 8;
		}

		@Override
		public int getIconHeight()
		{
			return 8;
		}
	}

	// ---------------------------------------------------------------- layouts

	/** The width a row inside a card has, before the first layout has told it. */
	private static int widthOf(Container target)
	{
		return target.getWidth() > 0 ? target.getWidth() : WRAP + 5;
	}

	/** Children left to right, on to a new line when one is full, each line centred on its tallest child. The height follows from the width. */
	private static final class Flow implements LayoutManager
	{
		private final int hgap;
		private final int vgap;

		Flow(int hgap, int vgap)
		{
			this.hgap = hgap;
			this.vgap = vgap;
		}

		@Override
		public void addLayoutComponent(String name, Component comp)
		{
		}

		@Override
		public void removeLayoutComponent(Component comp)
		{
		}

		@Override
		public Dimension preferredLayoutSize(Container target)
		{
			return arrange(target, false);
		}

		@Override
		public Dimension minimumLayoutSize(Container target)
		{
			return arrange(target, false);
		}

		@Override
		public void layoutContainer(Container target)
		{
			arrange(target, true);
		}

		private Dimension arrange(Container target, boolean place)
		{
			Insets in = target.getInsets();
			int width = widthOf(target) - in.left - in.right;
			List<Component> line = new ArrayList<>();
			int x = 0;
			int y = in.top;
			int widest = 0;
			for (Component c : target.getComponents())
			{
				if (!c.isVisible())
				{
					continue;
				}
				int w = c.getPreferredSize().width;
				if (!line.isEmpty() && x + w > width)
				{
					y += finish(line, in.left, y, width, place) + vgap;
					x = 0;
				}
				line.add(c);
				x += w + hgap;
				widest = Math.max(widest, x - hgap);
			}
			y += finish(line, in.left, y, width, place);
			return new Dimension(in.left + Math.min(widest, width) + in.right, y + in.bottom);
		}

		/** Places one line and empties it; its height comes back. */
		private int finish(List<Component> line, int left, int y, int width, boolean place)
		{
			int height = 0;
			for (Component c : line)
			{
				height = Math.max(height, c.getPreferredSize().height);
			}
			if (place)
			{
				int x = left;
				for (Component c : line)
				{
					Dimension d = c.getPreferredSize();
					c.setBounds(x, y + (height - d.height) / 2, Math.min(d.width, width), d.height);
					x += d.width + hgap;
				}
			}
			line.clear();
			return height;
		}
	}

	/** One child at the left end of a line and one at the right. When the line is too short for both, the second goes below the first. */
	private static final class Ends implements LayoutManager
	{
		private final int gap;

		Ends(int gap)
		{
			this.gap = gap;
		}

		@Override
		public void addLayoutComponent(String name, Component comp)
		{
		}

		@Override
		public void removeLayoutComponent(Component comp)
		{
		}

		@Override
		public Dimension preferredLayoutSize(Container target)
		{
			Insets in = target.getInsets();
			Dimension a = target.getComponentCount() > 0 ? target.getComponent(0).getPreferredSize() : new Dimension();
			Dimension b = target.getComponentCount() > 1 ? target.getComponent(1).getPreferredSize() : new Dimension();
			boolean stacked = b.width > 0 && a.width + gap + b.width > widthOf(target) - in.left - in.right;
			return new Dimension(in.left + in.right + (stacked ? Math.max(a.width, b.width) : a.width + gap + b.width),
				in.top + in.bottom + (stacked ? a.height + 2 + b.height : Math.max(a.height, b.height)));
		}

		@Override
		public Dimension minimumLayoutSize(Container target)
		{
			return preferredLayoutSize(target);
		}

		@Override
		public void layoutContainer(Container target)
		{
			if (target.getComponentCount() == 0)
			{
				return;
			}
			Insets in = target.getInsets();
			int width = target.getWidth() - in.left - in.right;
			Component first = target.getComponent(0);
			Dimension a = first.getPreferredSize();
			if (target.getComponentCount() == 1)
			{
				first.setBounds(in.left, in.top, Math.min(a.width, width), a.height);
				return;
			}
			Component second = target.getComponent(1);
			Dimension b = second.getPreferredSize();
			if (a.width + gap + b.width > width)
			{
				first.setBounds(in.left, in.top, Math.min(a.width, width), a.height);
				second.setBounds(in.left, in.top + a.height + 2, Math.min(b.width, width), b.height);
				return;
			}
			int height = Math.max(a.height, b.height);
			first.setBounds(in.left, in.top + (height - a.height) / 2, a.width, a.height);
			second.setBounds(in.left + width - b.width, in.top + (height - b.height) / 2, b.width, b.height);
		}
	}

	/** Tiles in one row, all the same width unless a tile's text needs more; that one takes it from the rest, so a long number is never cut. */
	private static final class TileLayout implements LayoutManager
	{
		private final int gap;

		TileLayout(int gap)
		{
			this.gap = gap;
		}

		@Override
		public void addLayoutComponent(String name, Component comp)
		{
		}

		@Override
		public void removeLayoutComponent(Component comp)
		{
		}

		@Override
		public Dimension preferredLayoutSize(Container target)
		{
			Insets in = target.getInsets();
			int n = target.getComponentCount();
			int width = 0;
			int height = 0;
			for (Component c : target.getComponents())
			{
				Dimension d = c.getPreferredSize();
				width += d.width;
				height = Math.max(height, d.height);
			}
			return new Dimension(in.left + in.right + width + gap * Math.max(0, n - 1), in.top + in.bottom + height);
		}

		@Override
		public Dimension minimumLayoutSize(Container target)
		{
			return preferredLayoutSize(target);
		}

		@Override
		public void layoutContainer(Container target)
		{
			int n = target.getComponentCount();
			if (n == 0)
			{
				return;
			}
			Insets in = target.getInsets();
			int height = target.getHeight() - in.top - in.bottom;
			int[] widths = share(target, target.getWidth() - in.left - in.right - gap * (n - 1));
			int x = in.left;
			for (int i = 0; i < n; i++)
			{
				target.getComponent(i).setBounds(x, in.top, widths[i], height);
				x += widths[i] + gap;
			}
		}

		/** Equal shares of the room; a tile that needs more than its share gets what it needs and the others share what is left. */
		private static int[] share(Container target, int room)
		{
			int n = target.getComponentCount();
			int[] widths = new int[n];
			boolean[] wide = new boolean[n];
			int left = room;
			int even = n;
			boolean moved = true;
			while (moved && even > 0)
			{
				moved = false;
				for (int i = 0; i < n; i++)
				{
					int need = target.getComponent(i).getPreferredSize().width;
					if (!wide[i] && need > left / even)
					{
						wide[i] = true;
						widths[i] = need;
						left -= need;
						even--;
						moved = true;
						break;
					}
				}
			}
			if (left < 0)
			{
				// no room for every tile's text: equal shares, as a plain grid would give
				for (int i = 0; i < n; i++)
				{
					widths[i] = room / n;
				}
				return widths;
			}
			if (even == 0)
			{
				widths[n - 1] += left;
				return widths;
			}
			int spare = left % even;
			for (int i = 0; i < n; i++)
			{
				if (!wide[i])
				{
					widths[i] = left / even + (spare-- > 0 ? 1 : 0);
				}
			}
			return widths;
		}
	}
}
