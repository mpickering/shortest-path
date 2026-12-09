package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.AStarMinHeap;

/**
 * The sea in cells {@value #CELL} tiles a side, for one boat: a cell is in where the boat can be on some tile of it, and
 * two cells touching are joined where it can step from water in one to water in the next. A Dijkstra over the cells from
 * a goal gives, for every tile, a lower bound on the way there that goes round land at the cells' scale
 * ({@link #toward}), which a search aimed by a straight line alone can't see until it has filled every gulf facing the
 * goal.
 */
final class SeaCells
{
	static final int CELL = 8;
	// The 8 directions between cells, and each step's length in tenths of a cell
	private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1}, DY = {0, 1, 1, 1, 0, -1, -1, -1};
	private static final int[] STEP = {10, 14, 10, 14, 10, 14, 10, 14};
	// The octile steps run up to this much longer than a straight line between the same cells, and a tile can be anywhere
	// in its cell, so a cell's distance is shrunk by both to stay a lower bound
	private static final double OCTILE = 1.0824, SLACK_TILES = 2 * CELL * Math.sqrt(2);
	private static final int FAR = Integer.MAX_VALUE;
	// The cells built per kind and set of parts, once each
	private static final Map<Integer, SeaCells> BUILT = new HashMap<>();

	private final int x0, y0, width, height;
	// Per cell, a bit per direction it is joined to the next cell that way
	private final byte[] joins;
	// The last goal's distances, kept as the same target is asked for from many moorings
	private int[] lastGoal;
	private int[] lastDistances;

	private SeaCells(int x0, int y0, int width, int height)
	{
		this.x0 = x0;
		this.y0 = y0;
		this.width = width;
		this.height = height;
		this.joins = new byte[width * height];
	}

	/** The cells for {@code vessel}'s kind and parts, built on first ask. */
	static synchronized SeaCells of(SeaFlags flags, SailingVessel vessel)
	{
		int key = vessel.kind().ordinal() << 8 | partsKey(vessel);
		SeaCells cells = BUILT.get(key);
		if (cells == null || cells.flags != flags)
		{
			cells = build(flags, vessel);
			BUILT.put(key, cells);
		}
		return cells;
	}

	private SeaFlags flags;

	private static int partsKey(SailingVessel vessel)
	{
		int key = 0;
		for (shortestpath.sailing.SeaArea area : shortestpath.sailing.SeaArea.values())
			if (vessel.canEnter(area)) key |= 1 << area.ordinal();
		return key;
	}

	private static SeaCells build(SeaFlags flags, SailingVessel vessel)
	{
		int[] box = flags.seaBox();
		int cx0 = box[0] / CELL, cy0 = box[1] / CELL;
		SeaCells cells = new SeaCells(cx0 * CELL, cy0 * CELL, box[2] / CELL - cx0 + 1, box[3] / CELL - cy0 + 1);
		cells.flags = flags;
		for (int x = box[0]; x <= box[2]; x++)
		{
			for (int y = box[1]; y <= box[3]; y++)
			{
				if (!flags.water(vessel, x, y)) continue;
				// Steps east, north-east, north and north-west cover every pair of touching tiles once
				for (int d = 0; d < 4; d++)
				{
					int nx = x + DX[d], ny = y + DY[d];
					if (!flags.water(vessel, nx, ny)) continue;
					int a = cells.cell(x, y), b = cells.cell(nx, ny);
					if (a == b || a < 0 || b < 0) continue;
					int dir = cells.direction(a, b);
					cells.joins[a] |= (byte) (1 << dir);
					cells.joins[b] |= (byte) (1 << ((dir + 4) % 8));
				}
			}
		}
		return cells;
	}

	/**
	 * For each tile, the fewest ticks {@code vessel} could take to any of {@code goal} round land at the cells' scale,
	 * as a function from tile to thousandths of a tick; 0 where the cells can't tell.
	 */
	synchronized int[] toward(int[] goal)
	{
		int[] sorted = goal.clone();
		Arrays.sort(sorted);
		if (Arrays.equals(sorted, lastGoal)) return lastDistances;
		int[] dist = new int[joins.length];
		Arrays.fill(dist, FAR);
		AStarMinHeap open = new AStarMinHeap(1024);
		for (int tile : goal)
		{
			int c = cell(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
			if (c < 0 || dist[c] == 0) continue;
			dist[c] = 0;
			open.push(0, 0, c);
		}
		while (open.poll())
		{
			int c = open.state(), d = open.cost();
			if (d != dist[c]) continue;
			for (int dir = 0; dir < 8; dir++)
			{
				if ((joins[c] & 1 << dir) == 0) continue;
				int n = c + DX[dir] + DY[dir] * width, nd = d + STEP[dir];
				if (nd >= dist[n]) continue;
				dist[n] = nd;
				open.push(nd, nd, n);
			}
		}
		lastGoal = sorted;
		lastDistances = dist;
		return dist;
	}

	/** The bound in thousandths of a tick at tile, from distances by {@link #toward}, for a boat taking perTile ticks a tile. */
	int ticks(int[] dist, int tile, double perTile)
	{
		int c = cell(WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
		if (c < 0 || dist[c] == FAR) return 0;
		double tiles = dist[c] / 10.0 * CELL / OCTILE - SLACK_TILES;
		return tiles <= 0 ? 0 : (int) (tiles * perTile * 1000);
	}

	private int cell(int x, int y)
	{
		int cx = x / CELL - x0 / CELL, cy = y / CELL - y0 / CELL;
		return cx < 0 || cy < 0 || cx >= width || cy >= height ? -1 : cx + cy * width;
	}

	private int direction(int a, int b)
	{
		int dx = b % width - a % width, dy = b / width - a / width;
		for (int d = 0; d < 8; d++) if (DX[d] == dx && DY[d] == dy) return d;
		throw new IllegalStateException("cells not touching");
	}
}
