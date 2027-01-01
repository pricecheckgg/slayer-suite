package com.slayersuite.history;

import com.slayersuite.SlayerSuiteConfig;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.PostMenuSort;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.util.Text;

/**
 * An optional change to the left click, off unless the player turns it on: while a marked drop of yours lies under
 * the cursor, its Take goes to the top of the menu, so a click picks it up even when a monster stands on the tile.
 * Nothing is added to the menu and nothing is taken out; the options only change places.
 */
@Singleton
public class FloorLootMenu
{
	private final Client client;
	private final SlayerSuiteConfig config;
	private final TaskHistory history;
	private final FloorLootOverlay overlay;
	private int dropsTick = -1;
	private List<long[]> drops = Collections.emptyList();

	@Inject
	public FloorLootMenu(Client client, SlayerSuiteConfig config, TaskHistory history, FloorLootOverlay overlay)
	{
		this.client = client;
		this.config = config;
		this.history = history;
		this.overlay = overlay;
	}

	@Subscribe
	public void onPostMenuSort(PostMenuSort e)
	{
		if (!config.floorLootTakeFirst() || !config.floorLoot() || client.isMenuOpen())
		{
			return;
		}
		MenuEntry[] entries = client.getMenu().getMenuEntries();
		int at = takeIndex(entries, this::markedDrop);
		if (at >= 0 && at != entries.length - 1)
		{
			client.getMenu().setMenuEntries(lifted(entries, at));
		}
	}

	/** Whether a Take entry is for a drop of yours that the floor overlay marks. */
	private boolean markedDrop(MenuEntry m)
	{
		WorldView wv = client.getTopLevelWorldView();
		if (wv == null)
		{
			return false;
		}
		if (dropsTick != client.getTickCount())
		{
			// the menu is sorted every frame; the drops change once a tick at most
			dropsTick = client.getTickCount();
			drops = history.floorDrops();
		}
		if (drops.isEmpty())
		{
			return false;
		}
		WorldPoint at = WorldPoint.fromScene(wv, m.getParam0(), m.getParam1(), wv.getPlane());
		for (long[] d : drops)
		{
			int raw = (int) (d.length > 7 ? d[7] : d[3]);
			if (raw == m.getIdentifier() && d[2] == at.getPlane() && Math.abs(d[0] - at.getX()) <= FloorLootOverlay.SEARCH
				&& Math.abs(d[1] - at.getY()) <= FloorLootOverlay.SEARCH && overlay.marks((int) d[3], d[5]))
			{
				return true;
			}
		}
		return false;
	}

	/** The highest Take in the menu that the test accepts, or -1. The last entry is the one a left click takes. */
	static int takeIndex(MenuEntry[] entries, Predicate<MenuEntry> marked)
	{
		if (entries == null)
		{
			return -1;
		}
		for (int i = entries.length - 1; i >= 0; i--)
		{
			if (isTake(entries[i]) && marked.test(entries[i]))
			{
				return i;
			}
		}
		return -1;
	}

	static boolean isTake(MenuEntry m)
	{
		if (m == null || m.getOption() == null)
		{
			return false;
		}
		MenuAction t = m.getType();
		boolean ground = t == MenuAction.GROUND_ITEM_FIRST_OPTION || t == MenuAction.GROUND_ITEM_SECOND_OPTION || t == MenuAction.GROUND_ITEM_THIRD_OPTION
			|| t == MenuAction.GROUND_ITEM_FOURTH_OPTION || t == MenuAction.GROUND_ITEM_FIFTH_OPTION;
		return ground && Text.removeTags(m.getOption()).trim().equalsIgnoreCase("Take");
	}

	/** The same entries with the one at this place moved to the top; the others keep their order. */
	static MenuEntry[] lifted(MenuEntry[] entries, int index)
	{
		MenuEntry[] out = new MenuEntry[entries.length];
		int n = 0;
		for (int i = 0; i < entries.length; i++)
		{
			if (i != index)
			{
				out[n++] = entries[i];
			}
		}
		out[n] = entries[index];
		return out;
	}
}
