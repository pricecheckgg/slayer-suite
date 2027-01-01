package com.slayersuite.data;

import java.util.ArrayList;
import java.util.List;
import lombok.Data;

@Data
public class MonsterRecord
{
	private String name;
	private String label;
	private String wikiPage;
	private List<Integer> npcIds = new ArrayList<>();
	private Integer combat;
	private Integer combatMax;
	private Double slayerXp;
	private Double slayerXpMax;
	private Integer hitpoints;
	private Integer hitpointsMax;
	private String maxHit;
	private List<String> attackStyles = new ArrayList<>();
	private List<String> attributes = new ArrayList<>();
	private boolean poisonous;
	private boolean venomous;
	private boolean cannonImmune;
	private String elementalWeakness;
	private String category;
	private boolean superior;
	/**
	 * Counts for the task by the wiki's Slayer category, but the task page does not list it among its variants
	 * (a quest boss, a monster added to the game later). Known by name, so the attack guard and the hover card
	 * treat it as the task's; left out of the task's drop odds and poison check, which stay with the listed variants.
	 */
	private boolean extra;
	private List<String> locations = new ArrayList<>();
	private List<String> notes = new ArrayList<>();
	/** Rare drops (1/16 or rarer) from the wiki table, rarest first. */
	private List<DropRecord> drops = new ArrayList<>();
}
