package com.slayersuite.history;

import java.lang.reflect.Proxy;
import java.util.List;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** The always-mark list, and the optional rule that puts Take for a marked drop at the top of the menu. */
public class MarkedDropsTest
{
	@Test
	public void theListIsReadPerCommaWhateverTheSpacingOrCase()
	{
		List<String> names = MarkedDrops.names(" Ancient shard ,Dark totem*,, BRIMSTONE KEY ");
		assertEquals(3, names.size());
		assertEquals("ancient shard", names.get(0));
		assertEquals("dark totem*", names.get(1));
		assertEquals("brimstone key", names.get(2));
		assertTrue(MarkedDrops.names(null).isEmpty());
		assertTrue(MarkedDrops.names("  ,  ").isEmpty());
	}

	@Test
	public void theDefaultListMarksWhatAValueFilterHides()
	{
		List<String> names = MarkedDrops.names(MarkedDrops.DEFAULT);
		assertTrue(MarkedDrops.listed(names, "Ancient shard"));
		assertTrue(MarkedDrops.listed(names, "Dark totem base"));
		assertTrue(MarkedDrops.listed(names, "Dark totem middle"));
		assertTrue(MarkedDrops.listed(names, "Dark totem top"));
		assertTrue(MarkedDrops.listed(names, "Brimstone key"));
		assertTrue(MarkedDrops.listed(names, "Larran's key"));
		assertTrue(MarkedDrops.listed(names, "Clue scroll (hard)"));
		assertTrue(MarkedDrops.listed(names, "Scroll box (elite)"));
		assertFalse(MarkedDrops.listed(names, "Air battlestaff"));
		assertFalse(MarkedDrops.listed(names, "Ancient shards of glass"));
		assertFalse(MarkedDrops.listed(names, null));
	}

	@Test
	public void aStarStandsForAnyRunOfCharacters()
	{
		assertTrue(MarkedDrops.matches("dark totem*", "dark totem"));
		assertTrue(MarkedDrops.matches("*key", "brimstone key"));
		assertTrue(MarkedDrops.matches("clue*hard)", "clue scroll (hard)"));
		assertFalse(MarkedDrops.matches("clue*hard)", "clue scroll (elite)"));
		assertTrue(MarkedDrops.matches("*", "anything"));
		assertFalse(MarkedDrops.matches("key", "brimstone key"));
		assertFalse("a name shorter than the pieces does not match twice over", MarkedDrops.matches("ab*ba", "aba"));
	}

	private static MenuEntry entry(MenuAction type, String option, int itemId)
	{
		return (MenuEntry) Proxy.newProxyInstance(MarkedDropsTest.class.getClassLoader(), new Class<?>[]{MenuEntry.class}, (p, m, a) ->
		{
			switch (m.getName())
			{
				case "getType":
					return type;
				case "getOption":
					return option;
				case "getIdentifier":
					return itemId;
				case "toString":
					return option + " " + itemId;
				case "hashCode":
					return System.identityHashCode(p);
				case "equals":
					return p == a[0];
				default:
					Class<?> r = m.getReturnType();
					return r == boolean.class ? (Object) false : r == int.class ? (Object) 0 : null;
			}
		});
	}

	@Test
	public void takeForAMarkedDropGoesToTheTopAndNothingElseMoves()
	{
		MenuEntry cancel = entry(MenuAction.CANCEL, "Cancel", 0);
		MenuEntry walk = entry(MenuAction.WALK, "Walk here", 0);
		MenuEntry staff = entry(MenuAction.GROUND_ITEM_THIRD_OPTION, "Take", 1397);
		MenuEntry shard = entry(MenuAction.GROUND_ITEM_THIRD_OPTION, "<col=ff9040>Take</col>", 19677);
		MenuEntry examine = entry(MenuAction.EXAMINE_ITEM_GROUND, "Examine", 19677);
		MenuEntry attack = entry(MenuAction.NPC_SECOND_OPTION, "Attack", 423);
		// the last entry is the one a left click takes
		MenuEntry[] menu = {cancel, walk, examine, staff, shard, attack};
		int at = FloorLootMenu.takeIndex(menu, m -> m.getIdentifier() == 19677);
		assertEquals(4, at);
		MenuEntry[] out = FloorLootMenu.lifted(menu, at);
		assertEquals(menu.length, out.length);
		assertSame(shard, out[5]);
		assertSame(attack, out[4]);
		assertSame(staff, out[3]);
		assertSame(examine, out[2]);
		assertSame(walk, out[1]);
		assertSame(cancel, out[0]);
	}

	@Test
	public void onlyATakeCountsAndOnlyForAMarkedDrop()
	{
		MenuEntry attack = entry(MenuAction.NPC_SECOND_OPTION, "Attack", 423);
		MenuEntry examine = entry(MenuAction.EXAMINE_ITEM_GROUND, "Examine", 19677);
		MenuEntry staff = entry(MenuAction.GROUND_ITEM_THIRD_OPTION, "Take", 1397);
		assertEquals(-1, FloorLootMenu.takeIndex(new MenuEntry[]{examine, staff, attack}, m -> m.getIdentifier() == 19677));
		assertEquals(-1, FloorLootMenu.takeIndex(new MenuEntry[0], m -> true));
		assertEquals(-1, FloorLootMenu.takeIndex(null, m -> true));
		assertFalse(FloorLootMenu.isTake(attack));
		assertFalse(FloorLootMenu.isTake(examine));
		assertTrue(FloorLootMenu.isTake(staff));
		// the highest marked Take wins when two lie on the tile
		MenuEntry shard = entry(MenuAction.GROUND_ITEM_THIRD_OPTION, "Take", 19677);
		assertEquals(2, FloorLootMenu.takeIndex(new MenuEntry[]{shard, attack, staff}, m -> true));
	}

	@Test
	public void theListIsAskedOnceAnItemAndStartsOverWhenTheSettingChanges()
	{
		MarkedDrops.Memo memo = new MarkedDrops.Memo();
		int[] asked = {0};
		java.util.function.IntFunction<String> names = id ->
		{
			asked[0]++;
			return id == 19677 ? "Ancient shard" : id == 19679 ? "Dark totem base" : "Bones";
		};
		assertTrue(memo.listed(MarkedDrops.DEFAULT, 19677, names));
		assertTrue(memo.listed(MarkedDrops.DEFAULT, 19679, names));
		assertFalse(memo.listed(MarkedDrops.DEFAULT, 526, names));
		assertTrue(memo.listed(MarkedDrops.DEFAULT, 19677, names));
		assertEquals(3, asked[0]);
		// the list changed: bones are on it now, shards are not
		assertTrue(memo.listed("Bones", 526, names));
		assertFalse(memo.listed("Bones", 19677, names));
		// an empty list, no setting, and an item with no id name nothing
		assertFalse(memo.listed("", 19677, names));
		assertFalse(memo.listed(null, 19677, names));
		assertFalse(memo.listed(MarkedDrops.DEFAULT, -1, names));
	}

	@Test
	public void whatLiesOnTheFloorIsSaidByNameWhenItHasNoPrice()
	{
		// a shard or a totem piece is worth nothing in gp, and is the very thing not to leave behind
		assertEquals("Ancient shard", FloorLootMath.what("Ancient shard", 0));
		assertEquals("12k gp", FloorLootMath.what(null, 12_000));
		assertEquals("Ancient shard and 12k gp", FloorLootMath.what("Ancient shard", 12_000));
		assertEquals("0 gp", FloorLootMath.what(null, 0));
	}
}
