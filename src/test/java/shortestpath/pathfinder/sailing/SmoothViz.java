package shortestpath.pathfinder.sailing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import org.junit.Assume;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.PathStep;
import shortestpath.pathfinder.TestWorldData;

/** QA only: one trip drawn by today's sea search and by the turn-limited search. Runs only with SMOOTH_VIZ="x0,y0,x1,y1,kind,speed". */
public class SmoothViz
{
	@Test
	public void export() throws IOException
	{
		String env = System.getenv("SMOOTH_VIZ");
		Assume.assumeTrue(env != null);
		String[] a = env.split(",");
		int from = WorldPointUtil.packWorldPoint(Integer.parseInt(a[0]), Integer.parseInt(a[1]), 0);
		int to = WorldPointUtil.packWorldPoint(Integer.parseInt(a[2]), Integer.parseInt(a[3]), 0);
		SailingVessel.Kind kind = SailingVessel.Kind.valueOf(a[4]);
		int speed = Integer.parseInt(a[5]);
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags flags = SeaFlags.of(map);
		SailingVessel vessel = SailingVessel.of(kind, speed).fullyFitted();
		SeaSearch.Path today = SeaSearch.sail(map, flags, vessel, new int[] {from}, new int[] {to});
		List<PathStep> steered = TestSail.sail(map, vessel.moves(), kind, from, to);
		StringBuilder json = new StringBuilder("{\"today\":[");
		if (today != null) for (int k = 0; k < today.tiles.length; k++) json.append(k == 0 ? "" : ",").append(xy(today.tiles[k]));
		json.append("],\"todayTicks\":").append(today == null ? -1 : today.ticks).append(",\"steered\":[");
		if (steered != null) for (int k = 0; k < steered.size(); k++) json.append(k == 0 ? "" : ",").append(xy(steered.get(k).getPackedPosition()));
		json.append("],\"steeredTicks\":").append(steered == null ? -1 : steered.size() - 1).append('}');
		Files.createDirectories(Paths.get("build"));
		Files.writeString(Paths.get("build", "smooth-viz.json"), json);
	}

	private static String xy(int tile)
	{
		return "[" + WorldPointUtil.unpackWorldX(tile) + "," + WorldPointUtil.unpackWorldY(tile) + "]";
	}
}
