package shortestpath.pathfinder;

import java.util.ArrayList;
import java.util.List;
import net.runelite.api.QuestState;
import org.junit.Assume;
import org.junit.Test;
import shortestpath.pathfinder.sailing.SailingFleet;
import shortestpath.pathfinder.sailing.SailingLegs;
import shortestpath.pathfinder.sailing.SailingVessel;
import shortestpath.pathfinder.sailing.SeaFlags;

/** QA only: the sailing layer's load time and heap, and what a fleet adds to an account refresh. Runs only with FOOTPRINT set. */
public class SailingFootprintProbe
{
	@Test
	public void sailingLayer() throws Exception
	{
		Assume.assumeTrue(System.getenv("FOOTPRINT") != null);
		long bestFlags = Long.MAX_VALUE, bestLegs = Long.MAX_VALUE, keptFlags = 0, keptLegs = 0;
		List<Object> hold = new ArrayList<>();
		for (int i = 0; i < 6; i++)
		{
			// A fresh map each time, so SeaFlags' cache decodes again
			CollisionMap map = new CollisionMap(SplitFlagMap.fromResources());
			long before = MapFootprintProbe.usedAfterGc();
			long started = System.nanoTime();
			SeaFlags flags = SeaFlags.of(map);
			long flagsTook = System.nanoTime() - started;
			long mid = MapFootprintProbe.usedAfterGc();
			started = System.nanoTime();
			SailingLegs legs = flags.legs();
			long legsTook = System.nanoTime() - started;
			long after = MapFootprintProbe.usedAfterGc();
			hold.add(legs);
			if (i > 0)
			{
				bestFlags = Math.min(bestFlags, flagsTook);
				bestLegs = Math.min(bestLegs, legsTook);
			}
			keptFlags = mid - before;
			keptLegs = after - mid;
			hold.clear();
		}
		System.out.println("FOOTPRINT sea flags decode best ms " + bestFlags / 1_000_000 + " kept KB " + keptFlags / 1024);
		System.out.println("FOOTPRINT legs decode best ms " + bestLegs / 1_000_000 + " kept KB " + keptLegs / 1024);

		// An account refresh, with no boats and with three boats moored everywhere
		SailingFleet three = new SailingFleet(List.of(
			SailingFleet.Boat.everywhere(SailingVessel.of(SailingVessel.Kind.RAFT, 256).fullyFitted()),
			SailingFleet.Boat.everywhere(SailingVessel.of(SailingVessel.Kind.SKIFF, 320).fullyFitted()),
			SailingFleet.Boat.everywhere(SailingVessel.of(SailingVessel.Kind.SLOOP, 384).fullyFitted())), null);
		for (SailingFleet fleet : new SailingFleet[] {SailingFleet.NONE, three})
		{
			long best = Long.MAX_VALUE, bestPrepare = Long.MAX_VALUE;
			for (int i = 0; i < 8; i++)
			{
				long started = System.nanoTime();
				PathfinderConfig config = SailingFuzzTest.config(fleet, 0, 99, QuestState.FINISHED, true, 5);
				long took = System.nanoTime() - started;
				started = System.nanoTime();
				config.prepareSailingCapability();
				long prepared = System.nanoTime() - started;
				if (i > 1)
				{
					best = Math.min(best, took);
					bestPrepare = Math.min(bestPrepare, prepared);
				}
			}
			System.out.println("FOOTPRINT refresh " + (fleet == SailingFleet.NONE ? "no boats" : "three boats") + " best ms "
				+ best / 1_000_000 + ", sailing prepare best ms " + bestPrepare / 1_000_000.0);
		}
	}
}
