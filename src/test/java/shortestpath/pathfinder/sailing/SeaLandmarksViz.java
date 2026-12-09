package shortestpath.pathfinder.sailing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;
import org.junit.Assume;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.TestWorldData;

/** Prototype only: data for a page explaining the landmark bound on one example. Runs only with LANDMARKS_VIZ set. */
public class SeaLandmarksViz
{
	private static final int[][] STEPS = {
		{1, 0, 4}, {-1, 0, 4}, {0, 1, 4}, {0, -1, 4},
		{1, 1, 5}, {1, -1, 5}, {-1, 1, 5}, {-1, -1, 5},
		{2, 1, 8}, {2, -1, 8}, {-2, 1, 8}, {-2, -1, 8}, {1, 2, 8}, {1, -2, 8}, {-1, 2, 8}, {-1, -2, 8}};
	private static final int[][] LANDMARKS = {{3026, 3959}, {3462, 2105}, {1017, 3034}, {1354, 3455}, {2801, 3427},
		{2149, 2105}, {1698, 4166}, {2311, 3059}, {2208, 3586}, {2937, 2732}, {1685, 2697}, {2363, 4075}, {2776, 2105},
		{1819, 3592}, {1569, 2105}, {2769, 3165}};
	private static final int MIN_X = 1016, MIN_Y = 2104, MAX_X = 3463, MAX_Y = 4167, CELL = 6;
	private final int width = MAX_X - MIN_X + 1, height = MAX_Y - MIN_Y + 1;

	@Test
	public void viz() throws IOException
	{
		Assume.assumeTrue(System.getenv("LANDMARKS_VIZ") != null);
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags flags = SeaFlags.of(map);
		SeaLandmarks landmarks = flags.landmarks();
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, 256).fullyFitted();
		List<SailingVessel> any = new ArrayList<>();
		for (SailingVessel.Kind kind : SailingVessel.Kind.values()) any.add(SailingVessel.of(kind, 384).fullyFitted());
		boolean[] anyWater = new boolean[width * height], raftWater = new boolean[width * height];
		for (int x = MIN_X; x <= MAX_X; x++)
			for (int y = MIN_Y; y <= MAX_Y; y++)
			{
				final int fx = x, fy = y;
				anyWater[i(x, y)] = any.stream().anyMatch(v -> flags.water(v, fx, fy));
				raftWater[i(x, y)] = flags.water(raft, x, y);
			}
		// The map, a cell per 6 x 6 tiles: 0 land, 1 water the raft sails, 2 water only other boats sail
		StringBuilder cells = new StringBuilder();
		for (int cy = (height - 1) / CELL; cy >= 0; cy--)
		{
			for (int cx = 0; cx * CELL < width; cx++)
			{
				int raftCount = 0, anyCount = 0;
				for (int dx = 0; dx < CELL; dx++)
					for (int dy = 0; dy < CELL; dy++)
					{
						int x = MIN_X + cx * CELL + dx, y = MIN_Y + cy * CELL + dy;
						if (x > MAX_X || y > MAX_Y) continue;
						if (raftWater[i(x, y)]) raftCount++;
						if (anyWater[i(x, y)]) anyCount++;
					}
				cells.append(raftCount * 3 >= CELL * CELL ? '1' : anyCount * 3 >= CELL * CELL ? '2' : '0');
			}
			cells.append('\n');
		}

		int target = WorldPointUtil.packWorldPoint(2716, 3757, 0);
		int[] over = Arrays.stream(Tiles.within(target, raft.kind().reach())).filter(t -> flags.water(raft, t)).toArray();
		double perTile = raft.moves().ticksPerTile();
		// The raft's true distance by water to the target from everywhere, and the way back
		int[][] fromTarget = flood(raftWater, over);
		StringBuilder moorings = new StringBuilder("[");
		for (SailingMooring mooring : SailingMoorings.all())
		{
			int[] castOff = flags.castOff(mooring, raft);
			if (!mooring.fits(raft) || castOff.length == 0) continue;
			int straight = SeaSearch.leastTicks(flags, raft, castOff, over);
			// Straight line alone: the open-water ticks to the target's box
			double line = Double.MAX_VALUE;
			for (int c : castOff)
				for (int o : over)
					line = Math.min(line, raft.moves().openWaterTicks(Math.abs(x(c) - x(o)), Math.abs(y(c) - y(o))));
			int bestTile = castOff[0], trueQ = Integer.MAX_VALUE;
			for (int c : castOff)
				if (fromTarget[0][i(x(c), y(c))] < trueQ)
				{
					trueQ = fromTarget[0][i(x(c), y(c))];
					bestTile = c;
				}
			// Which landmark gives the bound, and its distances
			char[] a = landmarks.at(bestTile), b = landmarks.at(over[0]);
			int bestL = -1, bestGap = 0;
			if (a != null && b != null)
				for (int l = 0; l < LANDMARKS.length; l++)
				{
					int gap = Math.max(a[2 * l] - b[2 * l + 1], b[2 * l] - a[2 * l + 1]);
					if (gap > bestGap)
					{
						bestGap = gap;
						bestL = l;
					}
				}
			if (moorings.length() > 1) moorings.append(',');
			moorings.append(String.format(Locale.ROOT,
				"{\"name\":\"%s\",\"x\":%d,\"y\":%d,\"line\":%d,\"landmark\":%d,\"true\":%s,\"by\":%d,\"aNear\":%d,\"aFar\":%d,\"bNear\":%d,\"bFar\":%d}",
				mooring.name().replace("\"", "'"), x(bestTile), y(bestTile), (int) line,
				straight, sailed(map, flags, raft, castOff, over), bestL,
				bestL < 0 ? 0 : (int) a[2 * bestL], bestL < 0 ? 0 : (int) a[2 * bestL + 1],
				bestL < 0 ? 0 : (int) b[2 * bestL], bestL < 0 ? 0 : (int) b[2 * bestL + 1]));
		}
		moorings.append(']');

		// Ways to draw: the raft's true way from two moorings, and the landmark's ways to the target and one mooring
		StringBuilder ways = new StringBuilder("{");
		for (String name : new String[] {"Port Piscarilius", "Rellekka", "Catherby"})
		{
			SailingMooring m = SailingMoorings.all().stream().filter(q -> q.name().equals(name)).findFirst().orElse(null);
			if (m == null) continue;
			SeaSearch.Path path = SeaSearch.sail(map, flags, raft, flags.castOff(m, raft), over);
			if (path == null) continue;
			if (ways.length() > 1) ways.append(',');
			ways.append('"').append(name).append("\":[");
			for (int k = 0; k < path.tiles.length; k++)
				ways.append(k == 0 ? "" : ",").append('[').append(x(path.tiles[k])).append(',').append(y(path.tiles[k])).append(']');
			ways.append(']');
		}
		ways.append('}');
		StringBuilder landmarkWays = new StringBuilder("[");
		for (int l = 0; l < LANDMARKS.length; l++)
		{
			int[][] fromL = flood(anyWater, new int[] {WorldPointUtil.packWorldPoint(LANDMARKS[l][0], LANDMARKS[l][1], 0)});
			if (l > 0) landmarkWays.append(',');
			int t = i(2716, 3757), r = i(2633, 3706);
			// Nearest any-water tiles to the target and Rellekka's berth
			t = nearestReached(fromL, 2716, 3757);
			r = nearestReached(fromL, 2788, 3404);
			landmarkWays.append("{\"toTarget\":").append(trace(fromL, t)).append(",\"toCatherby\":").append(trace(fromL, r))
				.append(",\"dTarget\":").append(fromL[0][t]).append(",\"dCatherby\":").append(fromL[0][r]).append('}');
		}
		landmarkWays.append(']');

		StringBuilder json = new StringBuilder("{");
		json.append("\"box\":[").append(MIN_X).append(',').append(MIN_Y).append(',').append(MAX_X).append(',').append(MAX_Y).append("],");
		json.append("\"cell\":").append(CELL).append(',');
		json.append("\"perTile\":").append(perTile).append(',');
		json.append("\"target\":[2716,3757],");
		json.append("\"landmarks\":").append(Arrays.deepToString(LANDMARKS)).append(',');
		json.append("\"moorings\":").append(moorings).append(',');
		json.append("\"ways\":").append(ways).append(',');
		json.append("\"landmarkWays\":").append(landmarkWays).append(',');
		json.append("\"cells\":\"").append(cells.toString().replace("\n", "|")).append("\"}");
		Files.createDirectories(Paths.get("build"));
		Files.writeString(Paths.get("build", "landmarks-viz.json"), json);
	}

	private static String sailed(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] from, int[] to)
	{
		SeaSearch.Path path = SeaSearch.sail(map, flags, vessel, from, to, 100000);
		return path == null ? "null" : Integer.toString(path.ticks);
	}

	private int nearestReached(int[][] flood, int x, int y)
	{
		for (int r = 0; r < 30; r++)
			for (int dx = -r; dx <= r; dx++)
				for (int dy = -r; dy <= r; dy++)
				{
					int nx = x + dx, ny = y + dy;
					if (nx < MIN_X || ny < MIN_Y || nx > MAX_X || ny > MAX_Y) continue;
					if (flood[0][i(nx, ny)] != Integer.MAX_VALUE) return i(nx, ny);
				}
		return i(x, y);
	}

	// The way back from index to the flood's start, every 8th tile, as [[x,y],...]
	private String trace(int[][] flood, int at)
	{
		StringBuilder out = new StringBuilder("[");
		int k = 0;
		while (at >= 0)
		{
			if (k++ % 8 == 0 || flood[1][at] < 0)
			{
				if (out.length() > 1) out.append(',');
				out.append('[').append(MIN_X + at / height).append(',').append(MIN_Y + at % height).append(']');
			}
			at = flood[1][at];
		}
		return out.append(']').toString();
	}

	private int i(int x, int y)
	{
		return (x - MIN_X) * height + (y - MIN_Y);
	}

	private static int x(int tile)
	{
		return WorldPointUtil.unpackWorldX(tile);
	}

	private static int y(int tile)
	{
		return WorldPointUtil.unpackWorldY(tile);
	}

	// Quarter tiles by water from any start, and the tile each was reached from
	private int[][] flood(boolean[] water, int[] starts)
	{
		int[] dist = new int[water.length], from = new int[water.length];
		Arrays.fill(dist, Integer.MAX_VALUE);
		Arrays.fill(from, -1);
		PriorityQueue<long[]> open = new PriorityQueue<>(Comparator.comparingLong(e -> e[0]));
		for (int s : starts)
		{
			int k = i(x(s), y(s));
			dist[k] = 0;
			open.add(new long[] {0, k});
		}
		while (!open.isEmpty())
		{
			long[] top = open.poll();
			int k = (int) top[1];
			if (top[0] != dist[k]) continue;
			int x = k / height, y = k % height;
			for (int[] s : STEPS)
			{
				int nx = x + s[0], ny = y + s[1];
				if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
				int n = nx * height + ny;
				if (!water[n] || dist[k] + s[2] >= dist[n]) continue;
				dist[n] = dist[k] + s[2];
				from[n] = k;
				open.add(new long[] {dist[n], n});
			}
		}
		return new int[][] {dist, from};
	}
}
