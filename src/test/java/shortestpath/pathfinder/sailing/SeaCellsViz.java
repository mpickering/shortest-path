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

/** Viz only: data for a page explaining the sea's cells, on one long trip. Runs only with GRID_VIZ set. */
public class SeaCellsViz
{
	@Test
	public void viz() throws IOException
	{
		Assume.assumeTrue(System.getenv("GRID_VIZ") != null);
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags flags = SeaFlags.of(map);
		int target = WorldPointUtil.packWorldPoint(1314, 2931, 0);
		SailingVessel fitted = SailingVessel.of(SailingVessel.Kind.RAFT, 384).fullyFitted();
		SailingVessel bare = SailingVessel.of(SailingVessel.Kind.RAFT, 384);
		StringBuilder json = new StringBuilder("{");
		json.append("\"target\":[1314,2931],");
		for (SailingVessel v : new SailingVessel[] {fitted, bare})
		{
			SeaCells cells = SeaCells.of(flags, v);
			int[] g = cells.geometryForViz();
			int[] over = over(flags, v, target);
			int[] dist = cells.toward(over);
			// Per cell: 255 no water, 254 water out of reach, else ticks by the aim at the cell's middle over 4
			StringBuilder field = new StringBuilder();
			for (int c = 0; c < dist.length; c++)
			{
				int value;
				if (!cells.wetForViz[c]) value = 255;
				else if (dist[c] == Integer.MAX_VALUE) value = 254;
				else
				{
					int x = g[0] + (c % g[2]) * SeaCells.CELL + 4, y = g[1] + (c / g[2]) * SeaCells.CELL + 4;
					int ticks = cells.aim(dist, WorldPointUtil.packWorldPoint(x, y, 0), v.moves().ticksPerTile()) / 1000;
					value = Math.min(253, ticks / 4);
				}
				field.append((char) ('!' + value % 94)).append((char) ('!' + value / 94));
			}
			String name = v == fitted ? "fitted" : "bare";
			json.append('"').append(name).append("\":{\"geometry\":").append(Arrays.toString(g)).append(",\"field\":\"")
				.append(field.toString().replace("\\", "\\\\").replace("\"", "\\\"")).append("\"},");
		}

		// Moorings' prices for the fitted raft: straight line and the cells'
		StringBuilder moorings = new StringBuilder("[");
		int[] over = over(flags, fitted, target);
		for (SailingMooring m : SailingMoorings.all())
		{
			int[] castOff = flags.castOff(m, fitted);
			if (!m.fits(fitted) || castOff.length == 0) continue;
			double line = Double.MAX_VALUE;
			for (int c : castOff)
				for (int o : over)
					line = Math.min(line, fitted.moves().openWaterTicks(Math.abs(x(c) - x(o)), Math.abs(y(c) - y(o))));
			int price = SeaSearch.leastTicks(flags, fitted, castOff, over);
			if (moorings.length() > 1) moorings.append(',');
			moorings.append(String.format(Locale.ROOT, "{\"name\":\"%s\",\"x\":%d,\"y\":%d,\"line\":%d,\"price\":%d}",
				m.name().replace("\"", "'"), x(castOff[0]), y(castOff[0]), (int) line, price));
		}
		json.append("\"moorings\":").append(moorings).append("],");

		// Three searches from Rimmington: by a straight line, by the cells, by the cells weighted
		SailingMooring rimmington = SailingMoorings.all().stream().filter(m -> m.name().equals("Rimmington")).findFirst().orElseThrow();
		int[] from = flags.castOff(rimmington, fitted);
		SeaCells cells = SeaCells.of(flags, fitted);
		int[] g = cells.geometryForViz();
		Object[][] runs = {{"line", false, 1.0, 400_000}, {"cells", true, 1.0, 8_000_000}, {"weighted", true, 1.05, 8_000_000}};
		json.append("\"runs\":[");
		for (int r = 0; r < runs.length; r++)
		{
			boolean[] touched = new boolean[g[2] * g[3]];
			int[] count = {0};
			long started = System.nanoTime();
			SeaSearch.Path path = SeaSearch.sailForViz(map, flags, fitted, from, over, (Boolean) runs[r][1], (Double) runs[r][2],
				(Integer) runs[r][3], tile ->
				{
					count[0]++;
					int cx = (x(tile) - g[0]) / SeaCells.CELL, cy = (y(tile) - g[1]) / SeaCells.CELL;
					if (cx >= 0 && cy >= 0 && cx < g[2] && cy < g[3]) touched[cx + cy * g[2]] = true;
				});
			long ms = (System.nanoTime() - started) / 1_000_000;
			StringBuilder bits = new StringBuilder();
			for (int c = 0; c < touched.length; c += 6)
			{
				int v = 0;
				for (int k = 0; k < 6 && c + k < touched.length; k++) if (touched[c + k]) v |= 1 << k;
				bits.append((char) ('0' + v));
			}
			if (r > 0) json.append(',');
			json.append("{\"name\":\"").append(runs[r][0]).append("\",\"settled\":").append(count[0]).append(",\"ms\":").append(ms)
				.append(",\"ticks\":").append(path == null ? "null" : Integer.toString(path.ticks)).append(",\"path\":[");
			if (path != null)
				for (int k = 0; k < path.tiles.length; k++)
					json.append(k == 0 ? "" : ",").append('[').append(x(path.tiles[k])).append(',').append(y(path.tiles[k])).append(']');
			json.append("],\"touched\":\"").append(bits.toString().replace("\\", "\\\\").replace("\"", "\\\"")).append("\"}");
		}
		json.append("],\"from\":[").append(x(from[0])).append(',').append(y(from[0])).append("]}");
		Files.createDirectories(Paths.get("build"));
		Files.writeString(Paths.get("build", "grid-viz.json"), json);
	}

	private static int[] over(SeaFlags flags, SailingVessel v, int target)
	{
		return Arrays.stream(Tiles.within(target, v.kind().reach())).filter(t -> flags.water(v, t)).toArray();
	}

	private static int x(int tile)
	{
		return WorldPointUtil.unpackWorldX(tile);
	}

	private static int y(int tile)
	{
		return WorldPointUtil.unpackWorldY(tile);
	}
}
