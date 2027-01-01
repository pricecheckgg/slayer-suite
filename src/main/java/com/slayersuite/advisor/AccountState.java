package com.slayersuite.advisor;

import com.slayersuite.readiness.ReadinessChecker;
import java.util.Locale;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.gameval.VarbitID;

/** Reads quest states, diary varbits, the spellbook and owned items from the client. Read-only. */
@Singleton
public class AccountState implements AccountView
{
	private final Client client;
	private final ReadinessChecker readiness;
	private final HouseScanner house;

	@Inject
	public AccountState(Client client, ReadinessChecker readiness, HouseScanner house)
	{
		this.client = client;
		this.readiness = readiness;
		this.house = house;
	}

	private QuestState state(String constant)
	{
		if (constant == null || client.getGameState() != GameState.LOGGED_IN)
		{
			return null;
		}
		try
		{
			return Quest.valueOf(constant).getState(client);
		}
		catch (IllegalArgumentException | NullPointerException e)
		{
			return null;
		}
	}

	@Override
	public boolean questFinished(String questConstant)
	{
		return state(questConstant) == QuestState.FINISHED;
	}

	@Override
	public boolean questStarted(String questConstant)
	{
		QuestState s = state(questConstant);
		return s == QuestState.FINISHED || s == QuestState.IN_PROGRESS;
	}

	@Override
	public boolean diaryComplete(String diaryKey)
	{
		if (diaryKey == null || client.getGameState() != GameState.LOGGED_IN)
		{
			return false;
		}
		int varbit;
		switch (diaryKey.toUpperCase(Locale.ROOT))
		{
			case "KOUREND_ELITE":
				varbit = VarbitID.KOUREND_DIARY_ELITE_COMPLETE;
				break;
			case "KOUREND_HARD":
				varbit = VarbitID.KOUREND_DIARY_HARD_COMPLETE;
				break;
			case "LUMBRIDGE_ELITE":
				varbit = VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE;
				break;
			case "DESERT_HARD":
				varbit = VarbitID.DESERT_DIARY_HARD_COMPLETE;
				break;
			case "DESERT_ELITE":
				varbit = VarbitID.DESERT_DIARY_ELITE_COMPLETE;
				break;
			case "MORYTANIA_HARD":
				varbit = VarbitID.MORYTANIA_DIARY_HARD_COMPLETE;
				break;
			case "MORYTANIA_ELITE":
				varbit = VarbitID.MORYTANIA_DIARY_ELITE_COMPLETE;
				break;
			case "FREMENNIK_HARD":
				varbit = VarbitID.FREMENNIK_DIARY_HARD_COMPLETE;
				break;
			case "FREMENNIK_ELITE":
				varbit = VarbitID.FREMENNIK_DIARY_ELITE_COMPLETE;
				break;
			case "KANDARIN_HARD":
				varbit = VarbitID.KANDARIN_DIARY_HARD_COMPLETE;
				break;
			case "WESTERN_ELITE":
				varbit = VarbitID.WESTERN_DIARY_ELITE_COMPLETE;
				break;
			case "WILDERNESS_HARD":
				varbit = VarbitID.WILDERNESS_DIARY_HARD_COMPLETE;
				break;
			default:
				return false;
		}
		return client.getVarbitValue(varbit) == 1;
	}

	@Override
	public int spellbook()
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return -1;
		}
		return client.getVarbitValue(VarbitID.SPELLBOOK);
	}

	@Override
	public boolean ownsItem(String itemName)
	{
		return readiness.owns(itemName);
	}

	@Override
	public boolean hasHouseFacility(String facility)
	{
		return house.has(facility);
	}

	@Override
	public boolean jewelleryBoxCovers(String itemName)
	{
		return house.jewelleryBoxCovers(itemName);
	}

	@Override
	public boolean houseScanned()
	{
		return house.scanned();
	}

	/** How many passes over many spots are running; see {@link #beginPass()}. */
	private int passes;
	private Boolean passHome;
	private Boolean passRings;
	private Boolean passCannon;

	/**
	 * Starts a pass over many spots, such as one ranking of a task's locations. Until the matching {@link #endPass()}
	 * the way home, the fairy rings and the cannon are each worked out once, not once for every teleport of every spot:
	 * nothing they rest on can change inside one call on the client thread. Client thread.
	 */
	void beginPass()
	{
		if (passes++ == 0)
		{
			passHome = passRings = passCannon = null;
		}
	}

	void endPass()
	{
		if (passes > 0 && --passes == 0)
		{
			passHome = passRings = passCannon = null;
		}
	}

	@Override
	public boolean canTeleportHome()
	{
		if (passes == 0)
		{
			return homeNow();
		}
		if (passHome == null)
		{
			passHome = homeNow();
		}
		return passHome;
	}

	private boolean homeNow()
	{
		if (ownsItem("Teleport to house") || ownsItem("Construction cape") || ownsItem("Max cape"))
		{
			return true;
		}
		return spellbook() == 0 && skillLevel("MAGIC") >= 40;
	}

	@Override
	public boolean fairyRingsUsable()
	{
		if (passes == 0)
		{
			return ringsNow();
		}
		if (passRings == null)
		{
			passRings = ringsNow();
		}
		return passRings;
	}

	private boolean ringsNow()
	{
		if (!questStarted("FAIRYTALE_II__CURE_A_QUEEN"))
		{
			return false;
		}
		return ownsItem("Dramen staff") || ownsItem("Lunar staff") || diaryComplete("LUMBRIDGE_ELITE");
	}

	@Override
	public boolean ownsCannon()
	{
		if (passes == 0)
		{
			return cannonNow();
		}
		if (passCannon == null)
		{
			passCannon = cannonNow();
		}
		return passCannon;
	}

	private boolean cannonNow()
	{
		return ownsItem("Cannon base") && ownsItem("Cannon barrels") && ownsItem("Cannon furnace") && ownsItem("Cannon stand");
	}

	@Override
	public int skillLevel(String skillConstant)
	{
		if (skillConstant == null || client.getGameState() != GameState.LOGGED_IN)
		{
			return -1;
		}
		try
		{
			return client.getRealSkillLevel(Skill.valueOf(skillConstant.toUpperCase(Locale.ROOT)));
		}
		catch (IllegalArgumentException e)
		{
			return -1;
		}
	}

	/**
	 * The dock of each boat of yours that Teleport to Boat can reach: it has a greater teleport focus and lies at a
	 * dock, not lost, capsized or in a bottle. The game keeps a dock id and a focus value for each of five boat slots.
	 * Client thread.
	 */
	public java.util.List<Integer> boatDocks()
	{
		java.util.List<Integer> out = new java.util.ArrayList<>();
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return out;
		}
		int stride = VarbitID.SAILING_BOAT_2_OWNED - VarbitID.SAILING_BOAT_1_OWNED;
		for (int slot = 0; slot < BOAT_SLOTS; slot++)
		{
			int at = slot * stride;
			if (client.getVarbitValue(VarbitID.SAILING_BOAT_1_OWNED + at) == 0)
			{
				continue;
			}
			int dock = client.getVarbitValue(VarbitID.SAILING_BOAT_1_PORT + at);
			if (boatReachable(client.getVarbitValue(VarbitID.SAILING_BOAT_1_TELEPORT_FOCUS + at), dock) && !out.contains(dock))
			{
				out.add(dock);
			}
		}
		return out;
	}

	private static final int BOAT_SLOTS = 5;
	/** A slot's focus value for the greater teleport focus; the basic one only lets the boat be summoned. */
	static final int GREATER_FOCUS = 2;
	/** From this dock value up the boat is not at a dock: lost at sea, capsized, or bottled. */
	static final int DOCK_NOWHERE = 253;

	/** Whether Teleport to Boat reaches a boat with this focus value, moored at this dock value. */
	static boolean boatReachable(int focus, int dock)
	{
		return focus >= GREATER_FOCUS && dock >= 0 && dock < DOCK_NOWHERE;
	}

	public boolean bankEverSeen()
	{
		return readiness.getBankSeenAt() > 0;
	}
}
