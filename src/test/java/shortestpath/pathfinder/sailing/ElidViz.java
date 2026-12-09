package shortestpath.pathfinder.sailing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Assume;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.sailing.SeaArea;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.TestWorldData;

/** QA only: the sailing data for a box of the sea, for a close-up map. Runs only with ELID_VIZ set to "x0,y0,x1,y1". */
public class ElidViz
{
	@Test
	public void export() throws IOException
	{
		String env = System.getenv("ELID_VIZ");
		Assume.assumeTrue(env != null);
		String[] b = env.split(",");
		int x0 = Integer.parseInt(b[0]), y0 = Integer.parseInt(b[1]), x1 = Integer.parseInt(b[2]), y1 = Integer.parseInt(b[3]);
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags flags = SeaFlags.of(map);
		SailingVessel raft = SailingVessel.of(SailingVessel.Kind.RAFT, 256), fitted = raft.fullyFitted();
		SailingVessel skiff = SailingVessel.of(SailingVessel.Kind.SKIFF, 256).fullyFitted();
		BoatHull hull = BoatHull.of(raft);
		StringBuilder json = new StringBuilder("{\"box\":[" + env + "],\"rows\":[");
		for (int y = y1; y >= y0; y--)
		{
			json.append(y == y1 ? "\"" : ",\"");
			for (int x = x0; x <= x1; x++)
			{
				int tile = WorldPointUtil.packWorldPoint(x, y, 0);
				int headings = 0;
				if (flags.contains(tile)) for (int h = 0; h < 16; h++) if (hull.canMove(map, x, y, 0, h, 0, 0)) headings++;
				// sea, raft can be there, fully fitted raft, skiff, raft wide; area code; raft headings that fit
				int bits = (flags.contains(tile) ? 1 : 0) | (flags.water(raft, tile) ? 2 : 0) | (flags.water(fitted, tile) ? 4 : 0)
					| (flags.water(skiff, tile) ? 8 : 0) | (flags.wide(SailingVessel.Kind.RAFT, x, y) ? 16 : 0);
				SeaArea area = flags.area(tile);
				json.append(Integer.toHexString(bits)).append(':').append(area == null ? "-" : area.name().substring(0, 1))
					.append(':').append(headings).append(x == x1 ? "" : " ");
			}
			json.append('"');
		}
		json.append("],\"trips\":{");
		int[][] trips = {{3143, 2847, 3273, 2738}};
		for (int t = 0; t < trips.length; t++)
		{
			int from = WorldPointUtil.packWorldPoint(trips[t][0], trips[t][1], 0), to = WorldPointUtil.packWorldPoint(trips[t][2], trips[t][3], 0);
			SeaSearch.Path path = SeaSearch.sail(map, flags, raft,
				java.util.Arrays.stream(Tiles.within(from, 3)).filter(w -> flags.water(raft, w)).toArray(),
				java.util.Arrays.stream(Tiles.within(to, 3)).filter(w -> flags.water(raft, w)).toArray());
			json.append(t == 0 ? "" : ",").append("\"raft\":[");
			if (path != null)
				for (int k = 0; k < path.tiles.length; k++)
					json.append(k == 0 ? "" : ",").append('[').append(WorldPointUtil.unpackWorldX(path.tiles[k])).append(',')
						.append(WorldPointUtil.unpackWorldY(path.tiles[k])).append(']');
			json.append(']');
		}
		json.append("}}");
		Files.createDirectories(Paths.get("build"));
		Files.writeString(Paths.get("build", "elid-viz.json"), json);
	}
}
