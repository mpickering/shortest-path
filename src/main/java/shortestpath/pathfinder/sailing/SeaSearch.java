package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.astar.AStarMinHeap;

/**
 * A* over the tiles a boat can be on, by its own moves: each holds one of its 16 headings for 1, 2 or 4 ticks, slowed
 * where the water isn't wide ({@link SailingMoves#withSlow}), with the hull swept along it ({@link BoatHull#canMove}).
 * As on master's sailing search, each tile is settled once and the boat turns freely between moves, a turn costing a
 * thousandth of a tick so that of equally quick ways the one with the fewest turns wins. It aims at the goal by the
 * ticks a straight line takes in open water, which is exact there, so the search stays close to the way it finds.
 */
final class SeaSearch
{
	private static final int PER_TICK = 1000;
	// A way may take twice the ticks of a straight line, plus this many, or it isn't sailed
	private static final int SLACK_TICKS = 60;
	// The most tiles a search may settle before it gives up
	private static final int MAX_TILES = 400_000;
	// The most tiles between points drawn along a line
	private static final int MAX_RUN = 12;

	/** A way found: the tiles to draw it by, where it starts, turns, every few tiles along a line and ends; and its ticks. */
	static final class Path
	{
		final int[] tiles;
		final int ticks;

		Path(int[] tiles, int ticks)
		{
			this.tiles = tiles;
			this.ticks = ticks;
		}
	}

	private SeaSearch()
	{
	}

	/** The quickest way for {@code vessel} from any of {@code from} to any of {@code to}; null if it can't sail there. */
	static Path sail(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] from, int[] to)
	{
		if (from.length == 0 || to.length == 0) return null;
		Set<Integer> goal = new HashSet<>();
		int left = Integer.MAX_VALUE, bottom = Integer.MAX_VALUE, right = Integer.MIN_VALUE, top = Integer.MIN_VALUE;
		for (int tile : to)
		{
			goal.add(tile);
			left = Math.min(left, WorldPointUtil.unpackWorldX(tile));
			bottom = Math.min(bottom, WorldPointUtil.unpackWorldY(tile));
			right = Math.max(right, WorldPointUtil.unpackWorldX(tile));
			top = Math.max(top, WorldPointUtil.unpackWorldY(tile));
		}
		Search search = new Search(map, flags, vessel, left, bottom, right, top);
		int straight = Integer.MAX_VALUE;
		for (int tile : from) straight = Math.min(straight, search.estimate(tile));
		Path path = search.run(from, goal, (2 * (straight / PER_TICK) + SLACK_TICKS) * PER_TICK);
		search.hull.release();
		return path;
	}

	private static final class Search
	{
		private final CollisionMap map;
		private final SeaFlags flags;
		private final SailingVessel vessel;
		private final SailingMoves moves;
		private final int fullMoves;
		private final BoatHull hull;
		private final int left, bottom, right, top;
		// Each tile's least cost so far, and the move that reached it at that cost (-1 for a start)
		private final TileInts cost, via;

		Search(CollisionMap map, SeaFlags flags, SailingVessel vessel, int left, int bottom, int right, int top)
		{
			this.map = map;
			this.flags = flags;
			this.vessel = vessel;
			this.moves = vessel.moves().withSlow();
			this.fullMoves = vessel.moves().size();
			this.hull = BoatHull.of(vessel);
			this.left = left;
			this.bottom = bottom;
			this.right = right;
			this.top = top;
			cost = new TileInts(map.regionExtent(), Integer.MAX_VALUE, 0);
			via = new TileInts(map.regionExtent(), -1, -1);
		}

		// The ticks in open water to the nearest corner or side of the goal's box, in thousandths. The boat's moves are
		// the same mirrored, so no other tile in the box is quicker to reach
		int estimate(int tile)
		{
			int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
			int dx = Math.max(0, Math.max(left - x, x - right)), dy = Math.max(0, Math.max(bottom - y, y - top));
			return (int) (moves.openWaterTicks(dx, dy) * PER_TICK);
		}

		Path run(int[] from, Set<Integer> goal, int maxCost)
		{
			AStarMinHeap open = new AStarMinHeap(1024);
			for (int tile : from)
			{
				if (cost.get(tile) == 0) continue;
				cost.set(tile, 0);
				open.push(estimate(tile), 0, tile);
			}
			int settled = 0;
			while (open.poll())
			{
				int tile = open.state(), costSoFar = open.cost();
				if (costSoFar != cost.get(tile)) continue;
				if (goal.contains(tile)) return path(tile);
				if (++settled > MAX_TILES) return null;
				int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
				int arrived = via.get(tile), facing = arrived < 0 ? -1 : moves.heading(arrived);
				// In wide water the boat never needs to slow
				int tried = flags.wide(vessel.kind(), x, y) ? fullMoves : moves.size();
				for (int m = 0; m < tried; m++)
				{
					int dx = moves.dx(m), dy = moves.dy(m), heading = moves.heading(m);
					if (!flags.water(vessel, x + dx, y + dy)) continue;
					int next = WorldPointUtil.packWorldPoint(x + dx, y + dy, 0);
					int nextCost = costSoFar + moves.ticks(m) * PER_TICK + (facing >= 0 && heading != facing ? 1 : 0);
					if (nextCost >= cost.get(next)) continue;
					int toGo = estimate(next);
					if (nextCost + toGo > maxCost) continue;
					if (!flags.wideAlong(vessel.kind(), x, y, dx, dy) && !hull.canMove(map, x, y, 0, heading, dx, dy)) continue;
					cost.set(next, nextCost);
					via.set(next, m);
					open.push(nextCost + toGo, nextCost, next);
				}
			}
			return null;
		}

		// The way to tile, followed back by the moves that reached each tile. A tile is kept where the move changes (a
		// slowed move on the same heading goes a slightly different way), and every few tiles along a line
		private Path path(int tile)
		{
			List<Integer> back = new ArrayList<>();
			int ticks = 0;
			for (int at = tile, after = -1; ; )
			{
				int m = via.get(at);
				if (m < 0 || m != after || Tiles.distance(at, back.get(back.size() - 1)) >= MAX_RUN) back.add(at);
				if (m < 0) break;
				ticks += moves.ticks(m);
				after = m;
				at = WorldPointUtil.packWorldPoint(WorldPointUtil.unpackWorldX(at) - moves.dx(m), WorldPointUtil.unpackWorldY(at) - moves.dy(m), 0);
			}
			Collections.reverse(back);
			return new Path(back.stream().mapToInt(Integer::intValue).toArray(), ticks);
		}
	}
}
