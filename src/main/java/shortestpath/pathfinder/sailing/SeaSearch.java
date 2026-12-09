package shortestpath.pathfinder.sailing;

import java.util.*;
import lombok.AllArgsConstructor;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.astar.AStarMinHeap;

/**
 * A* over the tiles a boat can be on, by its own moves: each holds one of its 16 headings for 1, 2 or 4 ticks, slowed
 * where the water isn't wide ({@link SailingMoves#withSlow}), with the hull swept along it ({@link BoatHull#canMove}).
 * Each tile is settled once and the boat turns freely between moves, a turn costing a
 * thousandth of a tick so that of equally quick ways the one with the fewest turns wins. It aims at the goal by the
 * ticks a straight line takes in open water, which is exact there, so the search stays close to the way it finds.
 */
final class SeaSearch
{
	private static final int PER_TICK = 1000;
	// A way may take half as long again as the least it could, plus this many, or it isn't sailed
	private static final int SLACK_TICKS = 60;
	// The most tiles a search may settle before it gives up
	private static final int MAX_TILES = 400_000;
	// The most tiles between points drawn along a line
	private static final int MAX_RUN = 12;

	/** A way found: the tiles to draw it by, where it starts, turns, every few tiles along a line and ends; and its ticks. */
	@AllArgsConstructor
	static final class Path
	{
		final int[] tiles;
		final int ticks;
	}

	private SeaSearch()
	{
	}

	/** The quickest way for {@code vessel} from any of {@code from} to any of {@code to}; null if it can't sail there. */
	static Path sail(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] from, int[] to)
	{
		return sail(map, flags, vessel, from, to, Integer.MAX_VALUE);
	}

	/** As {@link #sail(CollisionMap, SeaFlags, SailingVessel, int[], int[])}, in at most {@code most} ticks. */
	static Path sail(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] from, int[] to, int most)
	{
		if (from.length == 0 || to.length == 0) return null;
		int[] goal = to.clone();
		Arrays.sort(goal);
		int least = leastTicks(flags, vessel, from, to);
		if (least == Integer.MAX_VALUE) return null;
		return new Search(map, flags, vessel, box(to), to).run(from, goal,
			(int) Math.min((long) Math.min(least + least / 2 + (long) SLACK_TICKS, most) * PER_TICK, Integer.MAX_VALUE));
	}

	/**
	 * The fewest ticks {@code vessel} could take from any of {@code from} to any of {@code to}: in a line in open water,
	 * or round what the sea's landmarks show is in the way; {@link Integer#MAX_VALUE} if no boat can get there.
	 */
	static int leastTicks(SeaFlags flags, SailingVessel vessel, int[] from, int[] to)
	{
		int[] box = box(to);
		int least = Integer.MAX_VALUE;
		for (int tile : from) least = Math.min(least, openWater(vessel.moves(), box, tile));
		int round = flags.landmarks().tiles(from, to);
		if (round == Integer.MAX_VALUE) return Integer.MAX_VALUE;
		return Math.max(least / PER_TICK, (int) (round * vessel.moves().ticksPerTile()));
	}

	// Whether the sea search aims by the landmarks too (prototype switch)
	private static final boolean AIM_BY_LANDMARKS = System.getenv("SEA_LANDMARK_SEARCH") != null;

	// The box around tiles: its left, bottom, right and top
	private static int[] box(int[] tiles)
	{
		int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		for (int tile : tiles)
		{
			box[0] = Math.min(box[0], WorldPointUtil.unpackWorldX(tile));
			box[1] = Math.min(box[1], WorldPointUtil.unpackWorldY(tile));
			box[2] = Math.max(box[2], WorldPointUtil.unpackWorldX(tile));
			box[3] = Math.max(box[3], WorldPointUtil.unpackWorldY(tile));
		}
		return box;
	}

	// The ticks in open water from tile to the nearest corner or side of box, in thousandths. The boat's moves are the
	// same mirrored, so no other tile in the box is quicker to reach
	private static int openWater(SailingMoves moves, int[] box, int tile)
	{
		int x = WorldPointUtil.unpackWorldX(tile), y = WorldPointUtil.unpackWorldY(tile);
		int dx = Math.max(0, Math.max(box[0] - x, x - box[2])), dy = Math.max(0, Math.max(box[1] - y, y - box[3]));
		return (int) (moves.openWaterTicks(dx, dy) * PER_TICK);
	}

	private static final class Search
	{
		private final CollisionMap map;
		private final SeaFlags flags;
		private final SailingVessel vessel;
		private final SailingMoves moves;
		private final int fullMoves;
		private final BoatHull hull;
		private final int[] box;
		// The landmarks' patches of the goal, to aim by; empty if not aiming by them
		private final char[][] goalPatches;
		private final SeaLandmarks landmarks;
		private final double perTile;
		// Each tile's least cost so far, and the move that reached it at that cost (-1 for a start)
		private final TileInts cost, via;

		Search(CollisionMap map, SeaFlags flags, SailingVessel vessel, int[] box, int[] goal)
		{
			this.landmarks = flags.landmarks();
			this.goalPatches = AIM_BY_LANDMARKS && Arrays.stream(goal).allMatch(t -> landmarks.at(t) != null)
				? landmarks.patchesOf(goal).values().toArray(new char[0][]) : new char[0][];
			this.perTile = vessel.moves().ticksPerTile() * PER_TICK * SeaLandmarks.TRUSTED / SeaLandmarks.UNITS;
			this.map = map;
			this.flags = flags;
			this.vessel = vessel;
			this.moves = vessel.moves().withSlow();
			this.fullMoves = vessel.moves().size();
			this.hull = BoatHull.of(vessel);
			this.box = box;
			cost = new TileInts(map.regionExtent(), Integer.MAX_VALUE, 0);
			via = new TileInts(map.regionExtent(), -1, -1);
		}

		int estimate(int tile)
		{
			int open = openWater(moves, box, tile);
			if (goalPatches.length == 0) return open;
			char[] here = landmarks.at(tile);
			if (here == null) return open;
			int least = Integer.MAX_VALUE;
			for (char[] goal : goalPatches) least = Math.min(least, SeaLandmarks.apart(here, goal));
			// Out of reach by the landmarks is left to the search, which won't find a way either
			if (least == Integer.MAX_VALUE) return open;
			return Math.max(open, (int) (least * perTile));
		}

		Path run(int[] from, int[] goal, int maxCost)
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
				if (Arrays.binarySearch(goal, tile) >= 0) return path(tile);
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
