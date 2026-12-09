package shortestpath.pathfinder.sailing;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.Assume;
import org.junit.Test;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.TestWorldData;

/**
 * Prototype, standing in for the tooling: floods the sea from a few landmarks spread far apart and writes each patch's
 * nearest and farthest distance to each into the collision map's sailing layer ({@link SeaLandmarks}). Runs only with
 * LANDMARKS_BUILD set (to the landmark count).
 */
public class SeaLandmarksBuild
{
	// Steps to the 16 neighbours a flood takes, and each one's length in quarter tiles, rounded down
	private static final int[][] STEPS = {
		{1, 0, 4}, {-1, 0, 4}, {0, 1, 4}, {0, -1, 4},
		{1, 1, 5}, {1, -1, 5}, {-1, 1, 5}, {-1, -1, 5},
		{2, 1, 8}, {2, -1, 8}, {-2, 1, 8}, {-2, -1, 8}, {1, 2, 8}, {1, -2, 8}, {-1, 2, 8}, {-1, -2, 8}};
	private static final int INF = Integer.MAX_VALUE;

	private int minX, minY, width, height;
	private boolean[] water;

	@Test
	public void build() throws IOException
	{
		String env = System.getenv("LANDMARKS_BUILD");
		Assume.assumeTrue(env != null);
		int count = Integer.parseInt(env);
		CollisionMap map = new CollisionMap(TestWorldData.map());
		SeaFlags flags = SeaFlags.of(map);
		List<SailingVessel> any = new ArrayList<>();
		for (SailingVessel.Kind kind : SailingVessel.Kind.values()) any.add(SailingVessel.of(kind, 384).fullyFitted());

		// The box of the sea, and the water any fully fitted boat can be on in it
		minX = Integer.MAX_VALUE;
		minY = Integer.MAX_VALUE;
		int maxX = 0, maxY = 0;
		for (int x = 0; x < 6400; x++)
			for (int y = 0; y < 6400; y++)
				if (flags.contains(WorldPointUtil.packWorldPoint(x, y, 0)))
				{
					minX = Math.min(minX, x);
					minY = Math.min(minY, y);
					maxX = Math.max(maxX, x);
					maxY = Math.max(maxY, y);
				}
		width = maxX - minX + 1;
		height = maxY - minY + 1;
		water = new boolean[width * height];
		int tiles = 0;
		for (int x = minX; x <= maxX; x++)
			for (int y = minY; y <= maxY; y++)
			{
				final int fx = x, fy = y;
				if (any.stream().anyMatch(v -> flags.water(v, fx, fy)))
				{
					water[index(x, y)] = true;
					tiles++;
				}
			}
		System.out.println("LANDMARKS sea box " + minX + "," + minY + " to " + maxX + "," + maxY + ", water tiles " + tiles);

		// Landmarks: each the water farthest from those before it, starting from the far side of Port Sarim's bay
		int[] nearest = new int[width * height];
		Arrays.fill(nearest, INF);
		int[] first = flood(index(3045, 3180));
		int next = farthest(first, null);
		List<int[]> floods = new ArrayList<>();
		List<Integer> chosen = new ArrayList<>();
		for (int l = 0; l < count; l++)
		{
			long started = System.nanoTime();
			int[] dist = flood(next);
			floods.add(dist);
			chosen.add(next);
			for (int i = 0; i < dist.length; i++) if (dist[i] < nearest[i]) nearest[i] = dist[i];
			System.out.println("LANDMARKS " + l + " at " + (minX + next / height) + "," + (minY + next % height) + " in "
				+ (System.nanoTime() - started) / 1_000_000 + " ms");
			next = farthest(nearest, null);
		}

		// Per patch of sea, per landmark, the nearest and farthest
		Map<Integer, char[]> patches = new TreeMap<>();
		for (int x = minX; x <= maxX; x++)
			for (int y = minY; y <= maxY; y++)
			{
				int i = index(x, y);
				if (!water[i]) continue;
				int key = x / SeaLandmarks.PATCH << 16 | y / SeaLandmarks.PATCH;
				char[] near = patches.computeIfAbsent(key, k ->
				{
					char[] fresh = new char[2 * count];
					for (int l = 0; l < count; l++)
					{
						fresh[2 * l] = (char) SeaLandmarks.FAR;
						fresh[2 * l + 1] = 0;
					}
					return fresh;
				});
				for (int l = 0; l < count; l++)
				{
					int d = floods.get(l)[i];
					int stored = d == INF ? SeaLandmarks.FAR : Math.min(d, SeaLandmarks.FAR - 1);
					if (stored != SeaLandmarks.FAR && (near[2 * l] == SeaLandmarks.FAR || stored < near[2 * l])) near[2 * l] = (char) stored;
					if (stored == SeaLandmarks.FAR || near[2 * l + 1] == SeaLandmarks.FAR) near[2 * l + 1] = (char) SeaLandmarks.FAR;
					else near[2 * l + 1] = (char) Math.max(near[2 * l + 1], stored);
				}
			}
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		DataOutputStream out = new DataOutputStream(bytes);
		out.writeByte(count);
		out.writeInt(patches.size());
		for (Map.Entry<Integer, char[]> patch : patches.entrySet())
		{
			out.writeShort(patch.getKey() >>> 16);
			out.writeShort(patch.getKey() & 0xFFFF);
			for (char c : patch.getValue()) out.writeChar(c);
		}
		out.flush();
		System.out.println("LANDMARKS patches " + patches.size() + ", entry " + bytes.size() / 1024 + " KB");
		Map<String, byte[]> set = new HashMap<>();
		set.put(SeaFlags.LAYER + "/" + SeaLandmarks.ENTRY, bytes.toByteArray());
		// The landmarks stand in for the table of nearest moorings, and the fingerprint says so
		set.put(SeaFlags.LAYER + "/nearby", null);
		set.put(SeaFlags.LAYER + "/" + SeaFlags.INPUTS, SailingDataFingerprint.of(
			Files.readAllBytes(Paths.get("src", "main", "resources", "collision-map.zip")), SailingMoorings.all())
			.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		write(set);
	}

	private int index(int x, int y)
	{
		return (x - minX) * height + (y - minY);
	}

	// The water tile with the greatest finite distance
	private int farthest(int[] dist, Object unused)
	{
		int best = -1;
		for (int i = 0; i < dist.length; i++) if (dist[i] != INF && (best < 0 || dist[i] > dist[best])) best = i;
		return best;
	}

	// Quarter tiles by water from start to every tile, INF out of reach
	private int[] flood(int start)
	{
		int[] dist = new int[water.length];
		Arrays.fill(dist, INF);
		long[] heap = new long[1 << 20];
		int size = 0;
		dist[start] = 0;
		heap[size++] = start;
		while (size > 0)
		{
			long top = heap[0];
			long last = heap[--size];
			// sift down
			int pos = 0;
			while (true)
			{
				int child = 2 * pos + 1;
				if (child >= size) break;
				if (child + 1 < size && heap[child + 1] < heap[child]) child++;
				if (heap[child] >= last) break;
				heap[pos] = heap[child];
				pos = child;
			}
			if (size > 0) heap[pos] = last;
			int d = (int) (top >>> 32), i = (int) top;
			if (d != dist[i]) continue;
			int x = i / height, y = i % height;
			for (int[] step : STEPS)
			{
				int nx = x + step[0], ny = y + step[1];
				if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
				int n = nx * height + ny;
				if (!water[n] || d + step[2] >= dist[n]) continue;
				dist[n] = d + step[2];
				if (size == heap.length) heap = Arrays.copyOf(heap, heap.length * 2);
				long item = (long) dist[n] << 32 | n;
				int at = size++;
				while (at > 0 && heap[(at - 1) / 2] > item)
				{
					heap[at] = heap[(at - 1) / 2];
					at = (at - 1) / 2;
				}
				heap[at] = item;
			}
		}
		return dist;
	}

	// The plugin's collision map with each entry of set set to its data, or removed for null, every other as it was
	private static void write(Map<String, byte[]> set) throws IOException
	{
		Path zip = Paths.get("src", "main", "resources", "collision-map.zip"), temp = Paths.get("build", "collision-map.zip.new");
		Files.createDirectories(temp.getParent());
		try (ZipFile in = new ZipFile(zip.toFile()); ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(temp)))
		{
			for (ZipEntry e : Collections.list(in.entries()))
			{
				if (set.containsKey(e.getName())) continue;
				out.putNextEntry(new ZipEntry(e.getName()));
				try (InputStream body = in.getInputStream(e))
				{
					body.transferTo(out);
				}
				out.closeEntry();
			}
			for (Map.Entry<String, byte[]> e : set.entrySet())
			{
				if (e.getValue() == null) continue;
				out.putNextEntry(new ZipEntry(e.getKey()));
				out.write(e.getValue());
				out.closeEntry();
			}
		}
		Files.move(temp, zip, StandardCopyOption.REPLACE_EXISTING);
	}
}
