package shortestpath.pathfinder;

import java.lang.management.ManagementFactory;
import org.junit.Assume;
import org.junit.Test;

/** QA only: how long the plugin's collision map takes to load and how much heap it keeps. Runs only with FOOTPRINT set. */
public class MapFootprintProbe
{
	static long usedAfterGc()
	{
		for (int i = 0; i < 5; i++)
		{
			System.gc();
			try
			{
				Thread.sleep(50);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
		}
		return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
	}

	@Test
	public void mapLoad()
	{
		Assume.assumeTrue(System.getenv("FOOTPRINT") != null);
		long best = Long.MAX_VALUE, kept = 0;
		for (int i = 0; i < 6; i++)
		{
			long before = usedAfterGc();
			long started = System.nanoTime();
			SplitFlagMap map = SplitFlagMap.fromResources();
			CollisionMap collision = new CollisionMap(map);
			long took = System.nanoTime() - started;
			if (i > 0) best = Math.min(best, took);
			kept = usedAfterGc() - before;
			if (collision.hashCode() == 42) System.out.print("");
		}
		System.out.println("FOOTPRINT map load best ms " + best / 1_000_000 + " kept KB " + kept / 1024);
	}
}
