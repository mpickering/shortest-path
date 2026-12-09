package shortestpath.pathfinder.sailing;

import java.util.*;
import org.junit.Assume;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.TestWorldData;

/** Prototype only: for a target at sea, per boat kind and mooring, what bodies, landmarks, a flood and the sea search say. */
public class DiagnoseReach
{
	@Test
	public void diagnose()
	{
		String env = System.getenv("DIAG_TARGET");
		Assume.assumeTrue(env != null);
		String[] xy = env.split(",");
		int target = WorldPointUtil.packWorldPoint(Integer.parseInt(xy[0]), Integer.parseInt(xy[1]), 0);
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags flags = SeaFlags.of(map);
		for (SailingVessel.Kind kind : SailingVessel.Kind.values())
		{
			SailingVessel v = SailingVessel.of(kind, 384).fullyFitted();
			int[] over = Arrays.stream(Tiles.within(target, kind.reach())).filter(t -> flags.water(v, t)).toArray();
			System.out.println("DIAG " + kind + " over " + over.length + " area " + flags.area(target));
			if (over.length == 0) continue;
			Map<Integer, Integer> flood = flood(flags, v, over);
			for (SailingMooring m : SailingMoorings.all())
			{
				int[] castOff = flags.castOff(m, v);
				if (!m.fits(v) || castOff.length == 0) continue;
				boolean connects = SeaSearch.leastTicks(flags, v, castOff, over) != Integer.MAX_VALUE;
				int least = SeaSearch.leastTicks(flags, v, castOff, over);
				int steps = Integer.MAX_VALUE;
				for (int c : castOff) steps = Math.min(steps, flood.getOrDefault(c, Integer.MAX_VALUE));
				if (!connects && steps == Integer.MAX_VALUE) continue;
				SeaCells cells = SeaCells.of(flags, v);
				int[] toGoal = cells.toward(over);
				int coarse = cells.aim(toGoal, castOff[0], v.moves().ticksPerTile()) / 1000;
				long started = System.nanoTime();
				SeaSearch.Path path = SeaSearch.sail(map, flags, v, castOff, over);
				System.out.println(String.format(Locale.ROOT, "DIAG %s %-24s connects %-5s coarse %-6d flood %-7s least %-6d sailed %-6s in %d ms",
					kind, m.name(), connects, coarse, steps == Integer.MAX_VALUE ? "none" : Integer.toString(steps), least,
					path == null ? "null" : Integer.toString(path.ticks), (System.nanoTime() - started) / 1_000_000));
			}
		}
	}

	// Steps by 8-neighbour moves over water v can be on, from any of starts
	private static Map<Integer, Integer> flood(SeaFlags flags, SailingVessel v, int[] starts)
	{
		Map<Integer, Integer> dist = new HashMap<>();
		ArrayDeque<Integer> open = new ArrayDeque<>();
		for (int s : starts)
		{
			dist.put(s, 0);
			open.add(s);
		}
		while (!open.isEmpty())
		{
			int t = open.poll(), d = dist.get(t), x = WorldPointUtil.unpackWorldX(t), y = WorldPointUtil.unpackWorldY(t);
			for (int dx = -1; dx <= 1; dx++)
				for (int dy = -1; dy <= 1; dy++)
				{
					int n = WorldPointUtil.packWorldPoint(x + dx, y + dy, 0);
					if ((dx | dy) == 0 || dist.containsKey(n) || !flags.water(v, n)) continue;
					dist.put(n, d + 1);
					open.add(n);
				}
		}
		return dist;
	}
}
