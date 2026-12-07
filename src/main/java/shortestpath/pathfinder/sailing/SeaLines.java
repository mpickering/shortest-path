package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;

/**
 * Draws a stretch at sea the way a boat sails it: a {@link SteeredSearch} over the boat's own moves, each on one of
 * its headings at its speed, with its hull swept along every move. So every line drawn can be sailed straight along,
 * and none crosses anything the hull would hit.
 */
final class SeaLines
{
	// How far past the straight way the flood guiding the search may look, for a way round a gap the boat doesn't fit
	private static final double ROOM = 2.0;
	// The most tiles the search may number before it gives up
	private static final int MAX_TILES = 400_000;
	// The most tiles between points along a line
	private static final int MAX_RUN = 12;

	private SeaLines()
	{
	}

	/**
	 * The boat's tiles from {@code from} to any of {@code to}: where it starts, wherever it changes heading, every few
	 * tiles along each heading held, and where it ends; null if the boat can't sail there.
	 *
	 * @param fast   the boat at its fastest, whose flood guides the search
	 * @param vessel the boat sailed, whose moves the lines follow
	 */
	static int[] sail(CollisionMap map, SeaFlags flags, SailingVessel fast, SailingVessel vessel, int from, int[] to)
	{
		Set<Integer> goal = new HashSet<>();
		for (int tile : to) goal.add(tile);
		if (goal.contains(from)) return new int[] {from};
		SeaFlood guide = SeaFlood.toward(map, flags, fast, to, from, Map.of(from, -1), 1, ROOM, () -> false);
		if (guide.at(from) == SeaFlood.UNREACHED) return null;
		SteeredSearch search = new SteeredSearch(map, flags, vessel, SeaGate.NONE);
		SteeredSearch.Path path = search.sailNear(new int[] {from}, new int[] {-1}, new int[] {0},
			tile -> guide.at(tile) == SeaFlood.UNREACHED ? SteeredSearch.NO_ROUTE : guide.at(tile),
			(tile, heading) -> goal.contains(tile), SeaFlood.ticks(guide.at(from)), MAX_TILES, () -> false);
		search.release();
		return path == null ? null : lines(path.tiles);
	}

	// The tiles of a path that start each line, and some along it, so that the way between any two is one heading held
	private static int[] lines(int[] tiles)
	{
		List<Integer> out = new ArrayList<>();
		out.add(tiles[0]);
		for (int i = 1; i < tiles.length; i++)
		{
			boolean last = i == tiles.length - 1;
			if (last || cross(tiles[i - 1], tiles[i], tiles[i + 1]) != 0
				|| Tiles.distance(out.get(out.size() - 1), tiles[i + 1]) > MAX_RUN) out.add(tiles[i]);
		}
		return out.stream().mapToInt(Integer::intValue).toArray();
	}

	// The turn at b from a to c: 0 when they are in a line
	private static long cross(int a, int b, int c)
	{
		long ux = WorldPointUtil.unpackWorldX(b) - WorldPointUtil.unpackWorldX(a);
		long uy = WorldPointUtil.unpackWorldY(b) - WorldPointUtil.unpackWorldY(a);
		long vx = WorldPointUtil.unpackWorldX(c) - WorldPointUtil.unpackWorldX(b);
		long vy = WorldPointUtil.unpackWorldY(c) - WorldPointUtil.unpackWorldY(b);
		return ux * vy - uy * vx;
	}
}
