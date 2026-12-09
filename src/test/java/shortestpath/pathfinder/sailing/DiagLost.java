package shortestpath.pathfinder.sailing;

import java.util.*;
import org.junit.Assume;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.TestWorldData;

/** QA only: why a route fitted with every part is lost. Runs only with DIAG_LOST set to "x,y,kind,speed". */
public class DiagLost
{
	@Test
	public void diagnose()
	{
		String env = System.getenv("DIAG_LOST");
		Assume.assumeTrue(env != null);
		String[] a = env.split(",");
		int target = WorldPointUtil.packWorldPoint(Integer.parseInt(a[0]), Integer.parseInt(a[1]), 0);
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags flags = SeaFlags.of(map);
		SailingVessel bare = SailingVessel.of(SailingVessel.Kind.valueOf(a[2]), Integer.parseInt(a[3]));
		System.out.println("DIAG target area " + flags.area(target));
		for (SailingVessel v : new SailingVessel[] {bare, bare.fullyFitted()})
		{
			int[] over = Arrays.stream(Tiles.within(target, v.kind().reach())).filter(t -> flags.water(v, t)).toArray();
			System.out.println("DIAG " + v + " over " + over.length);
			if (over.length == 0) continue;
			for (SailingMooring m : SailingMoorings.all())
			{
				int[] castOff = flags.castOff(m, v);
				if (!m.fits(v)) continue;
				if (castOff.length == 0)
				{
					System.out.println("DIAG " + (v.areas().isEmpty() ? "bare  " : "fitted") + " " + m.name() + " no cast-off tiles");
					continue;
				}
				int least = SeaSearch.leastTicks(flags, v, castOff, over);
				long started = System.nanoTime();
				SeaSearch.Path path = SeaSearch.sail(map, flags, v, castOff, over);
				
				System.out.println(String.format(Locale.ROOT, "DIAG %-6s %-24s least %-10d sailed %-6s in %d ms", v.areas().isEmpty() ? "bare" : "fitted",
					m.name(), least, path == null ? "null" : Integer.toString(path.ticks), (System.nanoTime() - started) / 1_000_000));
			}
		}
	}
}
