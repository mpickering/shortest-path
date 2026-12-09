package shortestpath.pathfinder;

import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import org.junit.Assume;
import org.junit.Test;
import shortestpath.TestShortestPathConfig;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.RoutingStatic;
import shortestpath.pathfinder.sailing.*;
import shortestpath.sailing.SeaArea;
import shortestpath.settings.TeleportationItem;
import shortestpath.transport.Transport;
import shortestpath.transport.TransportType;

/**
 * QA only, not for merging: random accounts, fleets, settings and routes, each checked against rules every route must
 * keep, and against variations that can only help or change nothing. Runs only with FUZZ_CASES set.
 */
public class SailingFuzzTest
{
	private static final int[] SPEEDS = {192, 256, 320, 384};
	private static final int[] RECOVERY = {SailingFleet.UNAVAILABLE, 0, 500, 4125, 20000};
	private static final int[] CARRIED = {0, 1000, 100000};
	private static final int[] LEVELS = {1, 40, 99};

	private static RoutingStatic routingStatic;
	private static SeaFlags sea;
	private static List<Integer> landPool;
	private static List<SailingMooring> moorings;

	/** One random case. */
	private static final class Case
	{
		long seed;
		SailingFleet fleet;
		int carried, levels, start, target;
		QuestState quests;
		boolean bankPath, seaTarget;
		String describe;
	}

	private static final class Outcome
	{
		boolean reached;
		int cost;
		PathTerminationReason reason;
		List<Integer> positions;
		List<PathStep> path;
		long millis;
		AStarPathfinder search;
		String error;
	}

	@Test
	public void randomRoutesKeepTheRules() throws Exception
	{
		String env = System.getenv("FUZZ_CASES");
		Assume.assumeTrue("set FUZZ_CASES to run", env != null);
		int cases = Integer.parseInt(env);
		long seed0 = Long.parseLong(Optional.ofNullable(System.getenv("FUZZ_SEED")).orElse("1"));
		int threads = Integer.parseInt(Optional.ofNullable(System.getenv("FUZZ_THREADS")).orElse("8"));
		routingStatic = TestWorldData.routingStatic();
		sea = SeaFlags.of(new CollisionMap(TestWorldData.map()));
		moorings = SailingMoorings.all();
		Set<Integer> land = new TreeSet<>(SailingMoorings.landTiles());
		TestWorldData.destinations().values().forEach(land::addAll);
		land.removeIf(sea::contains);
		landPool = new ArrayList<>(land);

		Path out = Paths.get("build", "fuzz");
		Files.createDirectories(out);
		ConcurrentLinkedQueue<String> rows = new ConcurrentLinkedQueue<>(), problems = new ConcurrentLinkedQueue<>();
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		List<Future<?>> futures = new ArrayList<>();
		for (int i = 0; i < cases; i++)
		{
			long seed = seed0 * 1_000_003L + i;
			String only = System.getenv("FUZZ_ONLY");
			if (only != null && !Arrays.asList(only.split(",")).contains(Long.toString(seed))) continue;
			futures.add(pool.submit(() -> runCase(seed, rows, problems)));
		}
		for (Future<?> f : futures) f.get();
		pool.shutdown();
		try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out.resolve("cases.tsv"))))
		{
			w.println("seed\treached\tcost\treason\tmillis\tcase");
			rows.forEach(w::println);
		}
		try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out.resolve("problems.txt"))))
		{
			problems.forEach(w::println);
		}
		System.out.println("FUZZ cases " + cases + " problems " + problems.size());
		assertTrue(problems.size() + " problems, see build/fuzz/problems.txt", problems.isEmpty());
	}

	private static void runCase(long seed, Queue<String> rows, Queue<String> problems)
	{
		Case c = generate(seed);
		List<String> found = new ArrayList<>();
		Outcome base = run(c, c.fleet, 100);
		if (System.getenv("FUZZ_DUMP") != null && base.path != null)
		{
			StringBuilder dump = new StringBuilder("DUMP " + seed + " " + c.describe + "\n");
			for (int i = 0; i < base.path.size(); i++)
			{
				PathStep step = base.path.get(i);
				dump.append(i).append(' ').append(str(step.getPackedPosition())).append(step.isSailing() ? " sail" : "")
					.append(step.getTransport() == null ? "" : " [" + step.getTransport().getType() + " " + step.getTransport().getDisplayInfo() + "]").append('\n');
			}
			System.out.println(dump);
		}
		rows.add(seed + "\t" + base.reached + "\t" + base.cost + "\t" + base.reason + "\t" + base.millis + "\t" + c.describe);
		if (base.error != null)
		{
			problems.add(seed + " ERROR " + base.error + " | " + c.describe);
			return;
		}
		if (base.reason == PathTerminationReason.CUTOFF_REACHED) found.add("cut off at 100 after " + base.millis + " ms");
		if (base.reached) checkPath(c, base, found);

		Random r = new Random(seed ^ 0x5DEECE66DL);
		// The same query again gives the same route
		if (r.nextInt(4) == 0)
		{
			Outcome again = run(c, c.fleet, 100);
			if (again.reached != base.reached || again.cost != base.cost || !again.positions.equals(base.positions))
				found.add("not deterministic: " + base.cost + " then " + again.cost);
		}
		// A boat that can be boarded nowhere changes nothing
		List<SailingFleet.Boat> boats = new ArrayList<>(c.fleet.boats());
		boats.add(SailingFleet.Boat.at(randomVessel(r), -1, SailingFleet.UNAVAILABLE));
		compare(c, base, run(c, new SailingFleet(boats, c.fleet.aboard()), 100), true, "unusable boat added", found);
		// Another boat can only help
		boats = new ArrayList<>(c.fleet.boats());
		boats.add(randomBoat(r));
		compare(c, base, run(c, new SailingFleet(boats, c.fleet.aboard()), 100), false, "boat added " + boats.get(boats.size() - 1).vessel(), found);
		// Every part fitted can only help
		if (!c.fleet.boats().isEmpty())
		{
			List<SailingFleet.Boat> fitted = c.fleet.boats().stream()
				.map(b -> SailingFleet.Boat.at(b.vessel().fullyFitted(), b.dock(), b.recoveryCost()))
				.collect(Collectors.toList());
			compare(c, base, run(c, new SailingFleet(fitted, c.fleet.aboard()), 100), false, "parts fitted", found);
		}
		// Ashore, no boats can't be quicker than some
		if (c.fleet.aboard() == null && !c.seaTarget)
			compare(c, run(c, SailingFleet.NONE, 100), base, false, "boats vs none (reversed)", found);
		// The plugin's default cutoff: what a player waiting on a slow route sees
		if (base.millis > 2000)
		{
			Outcome cut = run(c, c.fleet, 5);
			if (cut.reached != base.reached || cut.cost != base.cost)
				found.add("default cutoff changes it: " + base.reached + "/" + base.cost + " (" + base.millis + " ms) to "
					+ cut.reached + "/" + cut.cost + " " + cut.reason);
		}
		for (String f : found) problems.add(seed + " " + f + " | " + c.describe);
	}

	// with must be no worse than without; with same, identical
	private static void compare(Case c, Outcome without, Outcome with, boolean same, String what, List<String> found)
	{
		if (with.error != null)
		{
			found.add(what + ": ERROR " + with.error);
			return;
		}
		if (same)
		{
			if (with.reached != without.reached || with.cost != without.cost)
				found.add(what + ": changed " + without.reached + "/" + without.cost + " to " + with.reached + "/" + with.cost);
			return;
		}
		if (without.reached && !with.reached) found.add(what + ": lost the route (cost " + without.cost + ", " + with.reason + ")");
		else if (without.reached && with.cost > without.cost)
			found.add(what + ": dearer " + without.cost + " to " + with.cost);
	}

	private static void checkPath(Case c, Outcome o, List<String> found)
	{
		List<PathStep> path = o.path;
		if (path.isEmpty())
		{
			found.add("reached with an empty path");
			return;
		}
		if (path.get(0).getPackedPosition() != c.start) found.add("path starts at " + str(path.get(0).getPackedPosition()));
		SailingFleet.Aboard aboard = c.fleet.aboard();
		// Starting aboard: leave the boat only by a sailing transport
		if (aboard != null)
		{
			for (int i = 1; i < path.size(); i++)
			{
				Transport t = path.get(i).getTransport();
				if (t != null && t.getType() != TransportType.SAILING)
				{
					found.add("from aboard, " + t.getType() + " before leaving the boat at step " + i);
					break;
				}
				if (!path.get(i).isSailing() && t != null) break;
				if (!path.get(i).isSailing() && t == null)
				{
					found.add("from aboard, walked at step " + i + " " + str(path.get(i).getPackedPosition()));
					break;
				}
			}
		}
		// Each stretch at sea: on water its boat can be on, in moves no longer than a boat makes, from and to moorings
		for (int a = 0; a < path.size(); a++)
		{
			if (!path.get(a).isSailing()) continue;
			int b = a;
			while (b + 1 < path.size() && path.get(b + 1).isSailing()) b++;
			Transport after = b + 1 < path.size() ? path.get(b + 1).getTransport() : null;
			Transport shown = path.get(a).getTransport();
			Transport by = after != null && after.getType() == TransportType.SAILING ? after : shown;
			List<SailingVessel> vessels = new ArrayList<>();
			if (by != null && by.getSailing() != null)
			{
				SailingVessel.Kind kind = SailingVessel.Kind.ofGameType(by.getSailing().getBoatType());
				vessels = vesselsOf(c.fleet, kind);
			}
			else if (a == 0 && aboard != null) vessels = List.of(aboard.vessel());
			if (vessels.isEmpty()) found.add("stretch " + a + "-" + b + " with no boat known: " + by);
			for (int i = a; i <= b; i++)
			{
				int tile = path.get(i).getPackedPosition();
				boolean startTile = i == 0 && aboard != null;
				if (!startTile && !vessels.isEmpty() && vessels.stream().noneMatch(v -> SeaFlagsAccess.water(sea, v, tile)))
				{
					found.add("sailed tile " + str(tile) + " (area " + sea.area(tile) + ") not water for " + vessels + " at step " + i);
					break;
				}
				if (i > a && !vessels.isEmpty())
				{
					// Every tile along the drawn line is water the boat can be on
					int prev = path.get(i - 1).getPackedPosition();
					int x0 = WorldPointUtil.unpackWorldX(prev), y0 = WorldPointUtil.unpackWorldY(prev);
					int dx = WorldPointUtil.unpackWorldX(tile) - x0, dy = WorldPointUtil.unpackWorldY(tile) - y0;
					int samples = 4 * Math.max(Math.abs(dx), Math.abs(dy));
					String bad = null;
					for (int k = 1; k < samples && bad == null; k++)
					{
						double px = x0 + dx * (double) k / samples, py = y0 + dy * (double) k / samples;
						// Bad only if every tile the boat's centre could be counted in is bad, so rounding at a coast is no fault
						boolean ok = false;
						int near = WorldPointUtil.packWorldPoint((int) Math.round(px), (int) Math.round(py), 0);
						for (int fx = (int) Math.floor(px); fx <= (int) Math.ceil(px) && !ok; fx++)
							for (int fy = (int) Math.floor(py); fy <= (int) Math.ceil(py) && !ok; fy++)
							{
								int on = WorldPointUtil.packWorldPoint(fx, fy, 0);
								ok = (on == c.start && aboard != null) || vessels.stream().anyMatch(v -> SeaFlagsAccess.water(sea, v, on));
							}
						if (!ok) bad = str(near);
					}
					if (bad != null)
					{
						found.add("line " + str(prev) + " to " + str(tile) + " crosses " + bad + " (area " + sea.area(
							WorldPointUtil.packWorldPoint(Integer.parseInt(bad.split(",")[0]), Integer.parseInt(bad.split(",")[1]), 0))
							+ ", sea " + sea.contains(WorldPointUtil.packWorldPoint(Integer.parseInt(bad.split(",")[0]), Integer.parseInt(bad.split(",")[1]), 0))
							+ ") at step " + i + " for " + vessels + " by " + (by == null ? "the boat aboard" : by.getDisplayInfo()));
						break;
					}
					if (prev == tile && i > 1) found.add("repeated tile " + str(tile) + " at step " + i);
				}
			}
			if (after != null && after.getType() == TransportType.SAILING)
			{
				SailingMooring docked = SailingMoorings.atLand(after.getDestination());
				if (docked != null && !docked.inDockingRange(path.get(b).getPackedPosition()))
					found.add("docks at " + docked.name() + " from " + str(path.get(b).getPackedPosition()) + ", out of range");
			}
			a = b;
		}
		// A target at sea: arrived within the hull's reach
		if (c.seaTarget)
		{
			PathStep last = path.get(path.size() - 1);
			int tile = last.getPackedPosition();
			if (!last.isSailing()) found.add("sea target reached on foot at " + str(tile));
			else
			{
				// Arrived within the hull's reach of the boat sailed there: the one aboard, or the last boarded
				Transport boarded = null;
				for (PathStep step : path)
					if (step.getTransport() != null && step.getTransport().getType() == TransportType.SAILING) boarded = step.getTransport();
				List<SailingVessel> vessels = boarded == null ? (aboard == null ? List.of() : List.of(aboard.vessel()))
					: vesselsOf(c.fleet, SailingVessel.Kind.ofGameType(boarded.getSailing().getBoatType()));
				if (vessels.stream().noneMatch(v -> v.reaches(c.target, tile)))
					found.add("ends at " + str(tile) + ", " + Math.max(Math.abs(WorldPointUtil.unpackWorldX(tile) - WorldPointUtil.unpackWorldX(c.target)), Math.abs(WorldPointUtil.unpackWorldY(tile) - WorldPointUtil.unpackWorldY(c.target))) + " from the sea target, beyond " + vessels);
				if (aboard != null && boarded != null && boarded.getOrigin() == c.start && o.search.sailingArrivedTarget(tile) != c.target)
					found.add("aboard, not counted as arrived at " + str(tile));
			}
		}
	}

	private static List<SailingVessel> vesselsOf(SailingFleet fleet, SailingVessel.Kind kind)
	{
		List<SailingVessel> out = new ArrayList<>();
		for (SailingFleet.Boat boat : fleet.boats()) if (boat.vessel().kind() == kind) out.add(boat.vessel());
		if (fleet.aboard() != null && fleet.aboard().vessel().kind() == kind) out.add(fleet.aboard().vessel());
		return out;
	}

	private static Case generate(long seed)
	{
		Random r = new Random(seed);
		Case c = new Case();
		c.seed = seed;
		List<SailingFleet.Boat> boats = new ArrayList<>();
		int count = r.nextInt(4);
		for (int i = 0; i < count; i++) boats.add(randomBoat(r));
		SailingFleet.Aboard aboard = null;
		if (r.nextInt(10) < 3)
		{
			SailingVessel vessel = randomVessel(r).fullyFitted();
			int tile;
			if (r.nextInt(5) == 0)
			{
				List<SailingMooring> fits = moorings.stream().filter(m -> m.fits(vessel)).collect(Collectors.toList());
				tile = fits.get(r.nextInt(fits.size())).berthTile();
			}
			else tile = randomSea(r, vessel);
			aboard = new SailingFleet.Aboard(tile, vessel);
		}
		c.fleet = new SailingFleet(boats, aboard);
		c.carried = CARRIED[r.nextInt(CARRIED.length)];
		c.levels = LEVELS[r.nextInt(LEVELS.length)];
		c.quests = r.nextInt(3) == 0 ? QuestState.NOT_STARTED : QuestState.FINISHED;
		c.bankPath = r.nextBoolean();
		c.start = aboard != null ? aboard.tile() : r.nextInt(3) == 0 ? randomMooring(r).landTile() : landPool.get(r.nextInt(landPool.size()));
		int kind = r.nextInt(10);
		c.seaTarget = kind < 4;
		c.target = c.seaTarget ? randomSea(r, null) : kind < 7 ? randomMooring(r).landTile() : landPool.get(r.nextInt(landPool.size()));
		c.describe = "start " + str(c.start) + " target " + str(c.target) + (c.seaTarget ? " (sea)" : "") + " boats "
			+ c.fleet.boats().stream().map(b -> b.vessel() + "@" + (b.dock() == -2 ? "everywhere" : b.dock()) + "/" + b.recoveryCost())
			.collect(Collectors.toList()) + (aboard == null ? "" : " aboard " + aboard.vessel() + " at " + str(aboard.tile()))
			+ " carried " + c.carried + " levels " + c.levels + " quests " + c.quests + " bank " + c.bankPath;
		return c;
	}

	private static SailingVessel randomVessel(Random r)
	{
		SailingVessel.Kind kind = SailingVessel.Kind.values()[r.nextInt(SailingVessel.Kind.values().length)];
		SailingVessel vessel = SailingVessel.of(kind, SPEEDS[r.nextInt(SPEEDS.length)]);
		int parts = r.nextInt(5);
		if (parts == 0) return vessel.fullyFitted();
		if (parts == 1) return vessel;
		Set<SeaArea> areas = EnumSet.noneOf(SeaArea.class);
		for (SeaArea area : SeaArea.values()) if (r.nextInt(5) < 2) areas.add(area);
		return vessel.withAreas(areas);
	}

	private static SailingFleet.Boat randomBoat(Random r)
	{
		SailingVessel vessel = randomVessel(r);
		if (r.nextInt(6) == 0) return SailingFleet.Boat.everywhere(vessel);
		int dock = r.nextInt(8) == 0 ? -1 : randomMooring(r).dock();
		return SailingFleet.Boat.at(vessel, dock, RECOVERY[r.nextInt(RECOVERY.length)]);
	}

	private static SailingMooring randomMooring(Random r)
	{
		return moorings.get(r.nextInt(moorings.size()));
	}

	// A random sea tile, one vessel can be on if given
	private static int randomSea(Random r, SailingVessel vessel)
	{
		while (true)
		{
			int tile = WorldPointUtil.packWorldPoint(1400 + r.nextInt(2700), 2000 + r.nextInt(2200), 0);
			if (sea.contains(tile) && (vessel == null || SeaFlagsAccess.water(sea, vessel, tile))) return tile;
		}
	}

	private static Outcome run(Case c, SailingFleet fleet, int cutoff)
	{
		Outcome o = new Outcome();
		long started = System.nanoTime();
		try
		{
			PathfinderConfig config = config(fleet, c.carried, c.levels, c.quests, c.bankPath, cutoff);
			AStarPathfinder search = new AStarPathfinder(config, () -> routingStatic, null, c.start,
				Targets.at(Set.of(c.target)), null, 1, config.prepareSailingCapability());
			search.run();
			o.search = search;
			o.reached = search.getResult().isReached();
			o.cost = search.getResult().getPathCost();
			o.reason = search.getResult().getTerminationReason();
			o.path = search.getPath();
			o.positions = o.path.stream().map(PathStep::getPackedPosition).collect(Collectors.toList());
		}
		catch (Throwable t)
		{
			java.io.StringWriter sw = new java.io.StringWriter();
			t.printStackTrace(new PrintWriter(sw));
			o.error = sw.toString().lines().limit(8).collect(Collectors.joining(" / "));
		}
		o.millis = (System.nanoTime() - started) / 1_000_000;
		return o;
	}

	static PathfinderConfig config(SailingFleet fleet, int carried, int levels, QuestState quests, boolean bankPath,
		int cutoff)
	{
		Client client = mock(Client.class);
		ItemContainer inventory = mock(ItemContainer.class), bank = mock(ItemContainer.class);
		when(inventory.getItems()).thenReturn(new Item[] {new Item(ItemID.COINS, carried)});
		when(bank.getItems()).thenReturn(new Item[] {new Item(ItemID.COINS, 4125)});
		when(client.getItemContainer(InventoryID.INV)).thenReturn(inventory);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(client.getClientThread()).thenReturn(Thread.currentThread());
		when(client.getDBTableRows(DBTableID.Quest.ID)).thenReturn(List.of());
		when(client.getBoostedSkillLevel(any(Skill.class))).thenReturn(levels);
		when(client.getRealSkillLevel(any(Skill.class))).thenReturn(levels);
		TestShortestPathConfig settings = new TestShortestPathConfig();
		settings.setUseTeleportationItemsValue(bankPath ? TeleportationItem.INVENTORY_AND_BANK : TeleportationItem.NONE);
		settings.setCalculationCutoffValue(cutoff);
		settings.setIncludeBankPathValue(bankPath);
		PathfinderConfig config = new TestPathfinderConfig(client, settings, quests, true, true)
		{
			@Override
			protected SailingFleet sailingFleet()
			{
				return fleet;
			}
		};
		shortestpath.items.ItemStateService itemState = shortestpath.items.ItemStateTestServices.forTesting();
		config.setItemStateService(itemState);
		itemState.onContainerChanged(InventoryID.BANK, bank);
		config.refresh();
		return config;
	}

	private static String str(int tile)
	{
		return WorldPointUtil.unpackWorldX(tile) + "," + WorldPointUtil.unpackWorldY(tile) + "," + WorldPointUtil.unpackWorldPlane(tile);
	}
}
