package com.slayersuite;

import com.google.inject.Provides;
import com.slayersuite.advisor.Advisor;
import com.slayersuite.advisor.GpsOverlay;
import com.slayersuite.advisor.HouseScanner;
import com.slayersuite.advisor.OverlapOverlay;
import com.slayersuite.advisor.PathOverlay;
import com.slayersuite.advisor.RouteMapOverlay;
import com.slayersuite.advisor.RouteMinimapOverlay;
import com.slayersuite.route.RouteService;
import com.slayersuite.route.TransportLearner;
import com.slayersuite.advisor.PluginOverlap;
import com.slayersuite.advisor.SlayerSuitePanel;
import com.slayersuite.advisor.TravelData;
import com.slayersuite.alerts.AlertBannerOverlay;
import com.slayersuite.alerts.AlertEngine;
import com.slayersuite.card.NpcHoverOverlay;
import com.slayersuite.card.TaskCardOverlay;
import com.slayersuite.card.TaskChoiceOverlay;
import com.slayersuite.card.TaskCompleteOverlay;
import com.slayersuite.data.SlayerDataset;
import com.slayersuite.guard.AttackGuard;
import com.slayersuite.history.TaskHistory;
import com.slayersuite.readiness.ReadinessChecker;
import com.slayersuite.readiness.ReadinessOverlay;
import com.slayersuite.task.TaskTracker;
import com.slayersuite.trip.TripTracker;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.events.CommandExecuted;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import com.slayersuite.task.SuperiorSpawned;
import com.slayersuite.task.TaskFinished;
import com.slayersuite.trip.SuppliesLow;
import com.slayersuite.sounds.SoundPlayer;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.input.KeyManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDependency;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.slayer.SlayerPlugin;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.ui.overlay.OverlayManager;

/**
 * Slayer Suite: one task card, a readiness check at the bank, one prioritised
 * alert engine, an off-task attack guard, per-task history with a supply
 * forecast, and a couple of jingles. It reads
 * client state, draws overlays and notifies; it never acts in the game.
 */
@Slf4j
@PluginDescriptor(
	name = "Slayer Suite",
	internalName = "slayer-suite",
	description = "Slayer in one plugin: a task card with kills left, ETA, style and gear; a side panel that ranks spots for your account and guides you there; a readiness check at the bank; one alert engine with banner and sounds; task complete and level up cards; an off-task attack guard; and your own loot and history per task.",
	tags = {"slayer", "aio", "task", "alerts", "readiness", "superior", "afk", "bank", "combat", "eta", "gps", "panel", "loot", "history", "sounds"}
)
@PluginDependency(SlayerPlugin.class)
public class SlayerSuitePlugin extends Plugin
{
	public static final String VERSION = "0.8.16";

	@Inject
	private EventBus eventBus;
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private KeyManager keyManager;
	@Inject
	private ClientToolbar clientToolbar;
	@Inject
	private SlayerSuiteConfig config;

	@Inject
	private SlayerDataset dataset;
	@Inject
	private TaskTracker tracker;
	@Inject
	private ReadinessChecker readiness;
	@Inject
	private AlertEngine alerts;
	@Inject
	private AttackGuard guard;
	@Inject
	private TaskHistory history;
	@Inject
	private TripTracker trip;
	@Inject
	private TravelData travelData;
	@Inject
	private Advisor advisor;
	@Inject
	private com.slayersuite.data.TravelPoints travelPoints;
	@Inject
	private com.slayersuite.advisor.LoopGuide loopGuide;
	/** Built in startUp, after RuneLite's look and feel is installed, so it gets RuneLite's scrollbar and widgets. */
	private SlayerSuitePanel panel;
	@Inject
	private HouseScanner houseScanner;
	@Inject
	private PluginOverlap pluginOverlap;

	@Inject
	private TaskCardOverlay cardOverlay;
	@Inject
	private ReadinessOverlay readinessOverlay;
	@Inject
	private AlertBannerOverlay bannerOverlay;
	@Inject
	private GpsOverlay gpsOverlay;
	@Inject
	private PathOverlay pathOverlay;
	@Inject
	private RouteService routeService;
	@Inject
	private TransportLearner transportLearner;
	@Inject
	private RouteMinimapOverlay routeMinimapOverlay;
	@Inject
	private RouteMapOverlay routeMapOverlay;
	@Inject
	private com.slayersuite.history.FloorLootOverlay floorLootOverlay;
	@Inject
	private com.slayersuite.advisor.FairyDialOverlay fairyDialOverlay;
	@Inject
	private com.slayersuite.card.SuperiorOverlay superiorOverlay;
	@Inject
	private NpcHoverOverlay hoverOverlay;
	@Inject
	private TaskCompleteOverlay completeOverlay;
	@Inject
	private TaskChoiceOverlay choiceOverlay;
	@Inject
	private OverlapOverlay overlapOverlay;

	private NavigationButton navButton;

	@Inject
	private ConfigManager configManager;
	@Inject
	private Client client;
	@Inject
	private SoundPlayer sounds;
	@Inject
	private com.slayersuite.history.FloorLootMenu floorLootMenu;

	/** ::ss done | superior | alert | supplies | sound : fires the matching display for testing, records nothing. */
	@Subscribe
	public void onCommandExecuted(CommandExecuted e)
	{
		if (!"ss".equalsIgnoreCase(e.getCommand()) && !"slayersuite".equalsIgnoreCase(e.getCommand()))
		{
			return;
		}
		String what = e.getArguments() != null && e.getArguments().length > 0 ? e.getArguments()[0].toLowerCase() : "help";
		String task = tracker.hasTask() ? tracker.getTaskName() : "Test task";
		switch (what)
		{
			case "done":
				eventBus.post(new TaskFinished(task, 20, 12, true));
				say("test: task complete card, sound and alert");
				break;
			case "superior":
				tracker.testSuperior();
				say("test: superior card, sound and alert");
				break;
			case "level":
				history.testLevelUp();
				say("test: level up card");
				break;
			case "alert":
				alerts.testAlert();
				say("test: critical alert banner, notification and beep");
				break;
			case "supplies":
				eventBus.post(new SuppliesLow(12, 30, "food"));
				say("test: supplies-low alert");
				break;
			case "sound":
				sounds.play(SoundPlayer.Sound.TASK_DONE, config.soundVolume());
				say("test: task-done sound");
				break;
			case "vars":
				say(tracker.varReport());
				log.info("Slayer Suite ::ss vars -> {}", tracker.varReport());
				break;
			case "report":
				say(history.copyLastReport() ? "copied: " + history.getLastReport() : "no task finished yet this session");
				break;
			case "choice":
				say("task choice: " + choiceOverlay.report());
				break;
			default:
				say("::ss done | superior | level | alert | supplies | sound | report | choice | vars");
		}
	}

	private void say(String msg)
	{
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "<col=00a0ff>Slayer Suite:</col> " + msg, null);
	}

	@Provides
	SlayerSuiteConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(SlayerSuiteConfig.class);
	}

	/** Defaults written by an earlier build that later changed. Runs once per profile. */
	private void migrateDefaults()
	{
		if (configManager.getConfiguration(SlayerSuiteConfig.GROUP, "migration") == null)
		{
			configManager.setConfiguration(SlayerSuiteConfig.GROUP, "migration", "1");
		}
	}

	@Override
	protected void startUp()
	{
		if (!dataset.isLoaded())
		{
			dataset.load();
		}
		travelData.load();
		travelPoints.load();
		migrateDefaults();
		tracker.reset();
		readiness.reset();
		alerts.reset();
		history.reset();
		trip.reset();
		advisor.reset();
		houseScanner.reset();
		pluginOverlap.reset();
		panel = injector.getInstance(SlayerSuitePanel.class);
		advisor.setListener(panel::refreshLater);
		advisor.setOwnRatesSource(history::ownRates);
		try
		{
			sounds.setDirectory(getPluginDirectory().joinSegment("sounds"));
			// a new file: the old one could hold teleports taken for ways through the last object clicked
			transportLearner.setFile(getPluginDirectory().joinSegment("learned-ways.tsv"));
			log.debug("Slayer Suite: custom sounds are read from {}", sounds.getDirectory());
		}
		catch (java.io.IOException | RuntimeException e)
		{
			log.warn("Slayer Suite: no plugin folder for custom sounds ({})", e.toString());
		}

		eventBus.register(tracker);
		eventBus.register(readiness);
		eventBus.register(alerts);
		eventBus.register(guard);
		eventBus.register(history);
		eventBus.register(trip);
		eventBus.register(advisor);
		eventBus.register(loopGuide);
		eventBus.register(houseScanner);
		eventBus.register(pluginOverlap);
		routeService.guideWhen(injector.getInstance(com.slayersuite.task.SlayerMode.class)::active);
		routeService.start();
		eventBus.register(routeService);
		transportLearner.load();
		eventBus.register(transportLearner);
		keyManager.registerKeyListener(alerts.getPauseHotkey());

		overlayManager.add(cardOverlay);
		overlayManager.add(readinessOverlay);
		overlayManager.add(bannerOverlay);
		overlayManager.add(gpsOverlay);
		overlayManager.add(pathOverlay);
		overlayManager.add(routeMinimapOverlay);
		overlayManager.add(routeMapOverlay);
		overlayManager.add(floorLootOverlay);
		overlayManager.add(fairyDialOverlay);
		overlayManager.add(superiorOverlay);
		eventBus.register(fairyDialOverlay);
		eventBus.register(pathOverlay);
		overlayManager.add(hoverOverlay);
		overlayManager.add(completeOverlay);
		eventBus.register(completeOverlay);
		eventBus.register(floorLootMenu);
		overlayManager.add(choiceOverlay);
		overlayManager.add(overlapOverlay);
		eventBus.register(choiceOverlay);

		if (config.advisorPanel())
		{
			navButton = NavigationButton.builder()
				.tooltip("Slayer Suite")
				.icon(ImageUtil.loadImageResource(SlayerSuitePlugin.class, "/com/slayersuite/icon.png"))
				.priority(6)
				.panel(panel)
				.build();
			clientToolbar.addNavigation(navButton);
		}
		log.info("Slayer Suite {} started with {} tasks in the dataset", VERSION, dataset.getTasks().size());
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged e)
	{
		if (SlayerSuiteConfig.GROUP.equals(e.getGroup()) && "customChevronColour".equals(e.getKey()))
		{
			// picking a colour is the choice; the preset follows it without a second click
			configManager.setConfiguration(SlayerSuiteConfig.GROUP, "chevronColour", com.slayersuite.advisor.ChevronColour.CUSTOM);
		}
	}

	@Override
	protected void shutDown()
	{
		overlayManager.remove(cardOverlay);
		overlayManager.remove(readinessOverlay);
		overlayManager.remove(bannerOverlay);
		overlayManager.remove(gpsOverlay);
		overlayManager.remove(pathOverlay);
		overlayManager.remove(routeMinimapOverlay);
		overlayManager.remove(routeMapOverlay);
		overlayManager.remove(floorLootOverlay);
		overlayManager.remove(fairyDialOverlay);
		overlayManager.remove(superiorOverlay);
		eventBus.unregister(fairyDialOverlay);
		eventBus.unregister(pathOverlay);
		eventBus.unregister(routeService);
		eventBus.unregister(loopGuide);
		eventBus.unregister(transportLearner);
		routeService.stop();
		overlayManager.remove(hoverOverlay);
		overlayManager.remove(completeOverlay);
		eventBus.unregister(completeOverlay);
		eventBus.unregister(floorLootMenu);
		overlayManager.remove(choiceOverlay);
		overlayManager.remove(overlapOverlay);
		eventBus.unregister(choiceOverlay);
		if (navButton != null)
		{
			clientToolbar.removeNavigation(navButton);
			navButton = null;
		}
		advisor.setListener(null);
		panel = null;
		keyManager.unregisterKeyListener(alerts.getPauseHotkey());
		eventBus.unregister(pluginOverlap);
		eventBus.unregister(houseScanner);
		eventBus.unregister(advisor);
		eventBus.unregister(trip);
		eventBus.unregister(history);
		eventBus.unregister(guard);
		eventBus.unregister(alerts);
		eventBus.unregister(readiness);
		eventBus.unregister(tracker);
		alerts.reset();
		// what was measured since the last save is written before it is dropped
		history.flush();
		history.reset();
		trip.reset();
		advisor.reset();
		tracker.reset();
		readiness.reset();
	}

	/**
	 * The client is closing, and shutDown is not called then. The history saves once a minute, so up to a
	 * minute of kills, xp and loot would go. RuneLite writes the config to disk after the plugins have
	 * heard this, so putting the values into the config here is enough; nothing waits.
	 */
	@Subscribe
	public void onClientShutdown(net.runelite.client.events.ClientShutdown e)
	{
		history.flush();
	}
}
