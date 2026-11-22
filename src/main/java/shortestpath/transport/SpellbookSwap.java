package shortestpath.transport;

import java.util.*;

import net.runelite.api.gameval.VarbitID;
import shortestpath.requirement.model.*;

/**
 * Derives the teleports reachable through the Lunar spell Spellbook Swap,
 * which lets the player cast one spell from another spellbook within two
 * minutes and then returns them to Lunar. Since only one spell may be cast,
 * "Spellbook Swap, then Varrock Teleport" behaves as a single teleport
 * usable from anywhere, so each non-Lunar teleport spell gains a Lunar twin
 * that costs both spells' runes and both casts' time. No routing state is
 * needed; once the player swaps, the spellbook varbit change recalculates
 * the route onto the now directly castable spell.
 * <p>
 * Home teleports are left out: the wiki does not say whether they can be
 * the swapped-to spell.
 */
public final class SpellbookSwap
{
	/**
	 * The display-info prefix of a derived teleport, also the spell's name in
	 * the spellbook. The derived display info reads "Spellbook Swap: <spell>".
	 */
	public static final String NAME = "Spellbook Swap";

	private static final int LUNAR = 2;

	/**
	 * The swap cast itself: 96 Magic, Dream Mentor, 3 astral, 2 cosmic and 1
	 * law rune, cast from the Lunar spellbook. It locks the player for 4 ticks,
	 * and the right-click menu picks the spellbook without a dialog.
	 */
	private static final Transport SWAP = new Transport.TransportBuilder()
		.type(TransportType.TELEPORTATION_SPELL)
		.skillLevels("96 Magic")
		.quests("Dream Mentor")
		.itemRequirements("ASTRAL_RUNE=3&&COSMIC_RUNE=2&&LAW_RUNE=1")
		.duration(4)
		.displayInfo(NAME)
		.varbits(VarbitID.SPELLBOOK + "=" + LUNAR)
		.build();

	private SpellbookSwap()
	{
	}

	/**
	 * Adds the swapped twin of every loaded teleport spell cast from a
	 * spellbook other than Lunar, keyed like the spell under the undefined
	 * origin.
	 */
	static void addSwappedSpells(Map<Integer, Set<Transport>> transports)
	{
		Set<Transport> teleports = transports.get(Transport.UNDEFINED_ORIGIN);
		if (teleports == null)
		{
			return;
		}
		List<Transport> swapped = new ArrayList<>();
		for (Transport spell : teleports)
		{
			Transport twin = swapped(spell);
			if (twin != null)
			{
				swapped.add(twin);
			}
		}
		teleports.addAll(swapped);
	}

	/**
	 * The swapped twin of {@code spell}, or null when it is not a teleport
	 * spell or is already cast from the Lunar spellbook. The spell's
	 * spellbook requirement is dropped, since the swap supplies it; its
	 * other var requirements, such as a diary or the house location, stay.
	 */
	static Transport swapped(Transport spell)
	{
		if (!TransportType.TELEPORTATION_SPELL.equals(spell.getType()))
		{
			return null;
		}
		Set<VarRequirement> others = new HashSet<>();
		boolean otherBook = false;
		for (VarRequirement requirement : spell.getVarRequirements())
		{
			if (requirement.isVarbit() && requirement.getId() == VarbitID.SPELLBOOK)
			{
				otherBook = requirement.getCheckType() == VarCheckType.EQUAL && requirement.getValue() != LUNAR;
				if (!otherBook)
				{
					return null;
				}
				continue;
			}
			others.add(requirement);
		}
		return otherBook ? new Transport(SWAP, spell, others) : null;
	}
}
