package shortestpath.pathfinder.sailing;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import shortestpath.WorldPointUtil;

/**
 * Lower bounds on how far apart two stretches of sea are by water, from distances to a few landmarks (the {@value #ENTRY}
 * entry). Each 16 x 16 patch of sea holds, per landmark, the nearest and farthest its tiles are from the landmark by
 * water any boat could sail; by the triangle inequality, two tiles are at least as far apart as the difference of their
 * distances to any landmark. Distances are in quarter tiles, already cut a little so they never exceed a boat's way.
 */
public final class SeaLandmarks
{
	/** The entry's name in the sailing layer: the landmark count, the patch count, then per patch its x and y over the
	 * patch size, and per landmark its nearest and farthest (unsigned shorts, {@link #FAR} for out of reach). */
	public static final String ENTRY = "landmarks";
	static final int PATCH = SeaFlags.PATCH;
	/** A distance out of reach. */
	static final int FAR = 0xFFFF;
	/** Quarter tiles per tile. */
	static final int UNITS = 4;
	/** How much of a bound is trusted: the flood's 16 steps can run a little longer than a boat's line. */
	static final double TRUSTED = 0.95;

	public static final SeaLandmarks NONE = new SeaLandmarks(null);

	private final int count;
	// Per patch (x << 16 | y): per landmark, nearest then farthest
	private final Map<Integer, char[]> patches = new HashMap<>();

	SeaLandmarks(byte[] data)
	{
		if (data == null)
		{
			count = 0;
			return;
		}
		ByteBuffer in = ByteBuffer.wrap(data);
		count = in.get();
		for (int left = in.getInt(); left > 0; left--)
		{
			int patch = in.getShort() << 16 | in.getShort();
			char[] near = new char[2 * count];
			for (int i = 0; i < near.length; i++) near[i] = in.getChar();
			patches.put(patch, near);
		}
	}

	/** Whether there are landmarks to bound by. */
	public boolean present()
	{
		return count > 0;
	}

	/**
	 * The fewest tiles by water from any of {@code from} to any of {@code to}, as far as the landmarks show; 0 if they
	 * can't, {@link Integer#MAX_VALUE} if no boat can get there at all.
	 */
	int tiles(int[] from, int[] to)
	{
		if (count == 0) return 0;
		// A tile off the landmarks' water, as a berth, bounds nothing
		for (int tile : from) if (at(tile) == null) return 0;
		for (int tile : to) if (at(tile) == null) return 0;
		int least = Integer.MAX_VALUE;
		Map<Integer, char[]> fromPatches = patchesOf(from), toPatches = patchesOf(to);
		for (char[] a : fromPatches.values())
		{
			for (char[] b : toPatches.values())
			{
				least = Math.min(least, apart(a, b));
				if (least == 0) return 0;
			}
		}
		if (fromPatches.isEmpty() || toPatches.isEmpty()) return 0;
		return least == Integer.MAX_VALUE ? least : (int) (least * TRUSTED / UNITS);
	}

	/** The patches of {@code tiles}, for bounding many tiles against the same few. */
	Map<Integer, char[]> patchesOf(int[] tiles)
	{
		Map<Integer, char[]> found = new HashMap<>();
		for (int tile : tiles)
		{
			int key = patch(tile);
			char[] near = patches.get(key);
			if (near != null) found.put(key, near);
		}
		return found;
	}

	/** The patch data of {@code tile}, or null. */
	char[] at(int tile)
	{
		return patches.get(patch(tile));
	}

	// The least quarter tiles apart, by every landmark, of a tile in patch a and one in b; MAX_VALUE if out of reach
	static int apart(char[] a, char[] b)
	{
		int most = 0;
		for (int l = 0; l < a.length / 2; l++)
		{
			int aNear = a[2 * l], aFar = a[2 * l + 1], bNear = b[2 * l], bFar = b[2 * l + 1];
			// One reaches the landmark and the other can't at all: they are in different waters
			if (aNear == FAR && bNear != FAR || bNear == FAR && aNear != FAR) return Integer.MAX_VALUE;
			if (aNear != FAR && bFar != FAR) most = Math.max(most, aNear - bFar);
			if (bNear != FAR && aFar != FAR) most = Math.max(most, bNear - aFar);
		}
		return most;
	}

	static int patchKey(int tile)
	{
		return patch(tile);
	}

	private static int patch(int tile)
	{
		return WorldPointUtil.unpackWorldX(tile) / PATCH << 16 | WorldPointUtil.unpackWorldY(tile) / PATCH;
	}
}
