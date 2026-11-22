package shortestpath.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.*;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import org.junit.Test;
import shortestpath.requirement.model.*;

public class SpellbookSwapTest
{
	private static final String HEADER =
		"# Destination\tItems\tSkills\tQuests\tDuration\tDisplay info\tWilderness level\tVarbits\tVarPlayers\n";

	private static Map<Integer, Set<Transport>> load(String rows)
	{
		Map<Integer, Set<Transport>> transports = new HashMap<>();
		ResourceLoader.addTransportsFromContents(transports, HEADER + rows, TransportType.TELEPORTATION_SPELL, 0);
		SpellbookSwap.addSwappedSpells(transports);
		return transports;
	}

	private static Transport byDisplay(Map<Integer, Set<Transport>> transports, String displayInfo)
	{
		for (Transport transport : transports.get(Transport.UNDEFINED_ORIGIN))
		{
			if (displayInfo.equals(transport.getDisplayInfo()))
			{
				return transport;
			}
		}
		return null;
	}

	private static boolean satisfied(Transport transport, Map<Integer, Integer> items)
	{
		return transport.getItemRequirements().isSatisfiedBy(items, Set.of(), 0);
	}

	@Test
	public void swappedSpellCostsBothSpellsFromLunar()
	{
		Map<Integer, Set<Transport>> transports = load(
			"3213 3424 0\tAIR_RUNE=3&&FIRE_RUNE=1&&LAW_RUNE=1\t25 Magic\t\t4\tVarrock Teleport\t20\t4070=0\t\n");

		Transport swapped = byDisplay(transports, "Spellbook Swap: Varrock Teleport");
		assertNotNull(swapped);
		assertEquals(TransportType.TELEPORTATION_SPELL, swapped.getType());
		assertEquals(Transport.UNDEFINED_ORIGIN, swapped.getOrigin());
		assertEquals(byDisplay(transports, "Varrock Teleport").getDestination(), swapped.getDestination());
		assertEquals(96, swapped.getSkillLevels().get(Skill.MAGIC));
		assertEquals(Set.of(Quest.DREAM_MENTOR), swapped.getQuests());
		assertEquals(8, swapped.getDuration());
		assertEquals(20, swapped.getMaxWildernessLevel());
		assertEquals(Set.of(new VarRequirement(VarRequirement.VarType.VARBIT, VarbitID.SPELLBOOK, 2, VarCheckType.EQUAL)),
			swapped.getVarRequirements());
	}

	@Test
	public void sharedRunesAreSummed()
	{
		Transport swapped = byDisplay(load(
			"3213 3424 0\tAIR_RUNE=3&&FIRE_RUNE=1&&LAW_RUNE=1\t25 Magic\t\t4\tVarrock Teleport\t20\t4070=0\t\n"),
			"Spellbook Swap: Varrock Teleport");

		Map<Integer, Integer> items = new HashMap<>(Map.of(
			ItemID.ASTRALRUNE, 3, ItemID.COSMICRUNE, 2, ItemID.AIRRUNE, 3, ItemID.FIRERUNE, 1, ItemID.LAWRUNE, 1));
		assertFalse("one law rune pays only one of the two casts", satisfied(swapped, items));
		items.put(ItemID.LAWRUNE, 2);
		assertTrue(satisfied(swapped, items));
		items.remove(ItemID.COSMICRUNE);
		assertFalse(satisfied(swapped, items));
	}

	@Test
	public void otherVarRequirementsCarryOver()
	{
		Transport swapped = byDisplay(load(
			"3165 3479 0\tAIR_RUNE=3&&FIRE_RUNE=1&&LAW_RUNE=1\t25 Magic\t\t4\tVarrock Teleport: Grand Exchange\t20\t4070=0;4480=1\t\n"),
			"Spellbook Swap: Varrock Teleport: Grand Exchange");

		assertEquals(Set.of(
			new VarRequirement(VarRequirement.VarType.VARBIT, VarbitID.SPELLBOOK, 2, VarCheckType.EQUAL),
			new VarRequirement(VarRequirement.VarType.VARBIT, 4480, 1, VarCheckType.EQUAL)),
			swapped.getVarRequirements());
	}

	@Test
	public void spellQuestsAndHigherLevelsCarryOver()
	{
		Transport swapped = byDisplay(load(
			"2977 3873 0\tWATER_RUNE=8&&LAW_RUNE=2\t96 Magic\tDesert Treasure I\t4\tGhorrock Teleport\t20\t4070=1\t\n"),
			"Spellbook Swap: Ghorrock Teleport");

		assertEquals(Set.of(Quest.DREAM_MENTOR, Quest.DESERT_TREASURE_I), swapped.getQuests());
		assertEquals(96, swapped.getSkillLevels().get(Skill.MAGIC));
	}

	@Test
	public void lunarAndUngatedSpellsGetNoTwin()
	{
		Map<Integer, Set<Transport>> transports = load(
			"2113 3915 0\tEARTH_RUNE=2&&ASTRAL_RUNE=2&&LAW_RUNE=1\t69 Magic\tLunar Diplomacy\t4\tMoonclan Teleport\t20\t4070=2\t\n"
			+ "3213 3424 0\tLAW_RUNE=1\t25 Magic\t\t4\tUngated Teleport\t20\t\t\n");

		assertEquals(2, transports.get(Transport.UNDEFINED_ORIGIN).size());
	}

	@Test
	public void onlyTeleportSpellsAreSwapped()
	{
		Transport home = new Transport.TransportBuilder()
			.type(TransportType.TELEPORTATION_SPELL_HOME)
			.destination(1)
			.varbits("4070=0")
			.build();

		assertNull(SpellbookSwap.swapped(home));
	}

	@Test
	public void bundledSpellsGainTwins()
	{
		Map<Integer, Set<Transport>> transports = ResourceLoader.transports();

		Transport swapped = byDisplay(transports, "Spellbook Swap: Teleport to House");
		assertNotNull(swapped);
		assertTrue(swapped.getVarRequirements().stream()
			.anyMatch(r -> r.getId() == VarbitID.SPELLBOOK && r.getValue() == 2));
		assertNotNull(byDisplay(transports, "Spellbook Swap: Arceuus Library Teleport"));
		assertNull(byDisplay(transports, "Spellbook Swap: Catherby Teleport"));
	}
}
