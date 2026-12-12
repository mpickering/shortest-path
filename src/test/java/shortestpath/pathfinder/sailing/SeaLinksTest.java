package shortestpath.pathfinder.sailing;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.TestWorldData;
import shortestpath.sailing.BoatSpeed;
import shortestpath.sailing.SeaArea;

/** The sea links: the cave mouth into Wyrmscraig Cavern and the portals round Prifddinas. */
public class SeaLinksTest
{
	private static final CollisionMap MAP = new CollisionMap(TestWorldData.map());

	private static SailingVessel boat(SailingVessel.Kind kind)
	{
		return SailingVessel.of(kind, BoatSpeed.FASTEST).withAreas(SeaArea.ALL);
	}

	private static SailingMooring mooring(String name)
	{
		return SailingMoorings.all().stream().filter(m -> m.name().equals(name)).findFirst().orElseThrow();
	}

	private static boolean takesLink(SailingLegs.Leg leg, String name)
	{
		int[] tiles = SailingLegs.tiles(leg);
		for (int k = 1; k < tiles.length; k++)
		{
			int landing = SeaLinks.all().landing(tiles[k - 1], tiles[k]);
			if (landing >= 0 && SeaLinks.all().name(landing).equals(name)) return true;
		}
		return false;
	}

	@Test
	public void everyEndIsWaterForTheBoatsThatTakeIt()
	{
		SeaFlags flags = SeaFlags.of(MAP);
		SeaLinks links = SeaLinks.all();
		assertEquals(18, links.ends());
		for (int end = 0; end < links.ends(); end++)
		{
			boolean any = false;
			for (SailingVessel.Kind kind : SailingVessel.Kind.values())
			{
				if (links.allows(boat(kind), end)) any |= flags.water(boat(kind), links.tile(end));
			}
			assertTrue(links.name(end) + " end " + end, any);
		}
	}

	@Test
	public void aSkiffSailsIntoWyrmscraigCavernAndASloopCannot()
	{
		SailingLegs legs = SeaFlags.of(MAP).legs();
		SailingMooring island = mooring("Wyrmscraig"), cavern = mooring("Wyrmscraig Cavern");
		for (SailingVessel.Kind kind : new SailingVessel.Kind[] {SailingVessel.Kind.RAFT, SailingVessel.Kind.SKIFF})
		{
			SailingLegs.Leg in = legs.leg(boat(kind), island, cavern), out = legs.leg(boat(kind), cavern, island);
			assertNotNull(kind + " in", in);
			assertNotNull(kind + " out", out);
			assertTrue(kind + " in", takesLink(in, "Wyrmscraig Cavern"));
			assertTrue(kind + " out", takesLink(out, "Wyrmscraig Cavern"));
		}
		assertNull(legs.leg(boat(SailingVessel.Kind.SLOOP), island, cavern));
	}

	@Test
	public void somePortalShortensALeg()
	{
		SailingLegs legs = SeaFlags.of(MAP).legs();
		int taken = 0;
		for (SailingMooring from : SailingMoorings.all())
		{
			for (SailingMooring to : SailingMoorings.all())
			{
				SailingLegs.Leg leg = from == to ? null : legs.leg(boat(SailingVessel.Kind.SLOOP), from, to);
				if (leg != null && SailingLegs.tiles(leg).length > 0)
				{
					int[] tiles = SailingLegs.tiles(leg);
					for (int k = 1; k < tiles.length; k++)
					{
						int landing = SeaLinks.all().landing(tiles[k - 1], tiles[k]);
						if (landing >= 0 && SeaLinks.all().name(landing).startsWith("Portal")) taken++;
					}
				}
			}
		}
		assertTrue("legs through a portal: " + taken, taken > 0);
	}

	@Test
	public void aBoatWithoutTheKeelTakesNoPortal()
	{
		SailingVessel plain = SailingVessel.of(SailingVessel.Kind.SLOOP, BoatSpeed.FASTEST);
		for (int end = 0; end < SeaLinks.all().ends(); end++)
		{
			if (SeaLinks.all().name(end).startsWith("Portal")) assertFalse(SeaLinks.all().allows(plain, end));
		}
	}

	@Test
	public void theSeaSearchSailsOutOfTheCavern()
	{
		SeaFlags flags = SeaFlags.of(MAP);
		SailingVessel skiff = boat(SailingVessel.Kind.SKIFF);
		SailingMooring cavern = mooring("Wyrmscraig Cavern");
		int[] from = flags.castOff(cavern, skiff);
		int target = WorldPointUtil.packWorldPoint(2540, 2190, 0);
		assertTrue(flags.water(skiff, target));
		assertTrue(SeaSearch.leastTicks(flags, skiff, from, new int[] {target}) < Integer.MAX_VALUE);
		SeaSearch.Path path = SeaSearch.sail(MAP, flags, skiff, from, new int[] {target});
		assertNotNull(path);
		boolean linked = false;
		for (int k = 1; k < path.tiles.length; k++) linked |= SeaLinks.all().landing(path.tiles[k - 1], path.tiles[k]) >= 0;
		assertTrue(linked);
	}

	@Test
	public void aLinkIsNotDrawnAsSailed()
	{
		SeaLinks links = SeaLinks.all();
		List<PathStep> path = List.of(PathStep.sailing(links.tile(0), null), PathStep.sailing(links.tile(1), null));
		assertFalse(PathStep.sailedInto(path, 1));
	}
}
