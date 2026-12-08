package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.Value;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.astar.*;
import shortestpath.transport.*;

/**
 * What sailing adds to one route query. Between moorings a boat sails its stored legs, which are the account's own
 * transports ({@link SailingTransports}). The rest is planned here, each trip one {@link SeaSearch}, whose way is both
 * what the trip costs and what {@link #fill} draws:
 * <ul>
 * <li>To a target at sea, from the moorings a boat can be boarded at. The trip from the mooring quickest to reach the
 * target by sea ({@link SeaFlags#nearby}) is sailed before the route search, and shows whether the boat can get there
 * at all. From any other mooring it is sailed only once the route search reaches that mooring, and only within what
 * could still make a quicker route. The search's estimate is told the least each could take.</li>
 * <li>From the boat a route starts aboard: sailing straight to a target at sea, or docking at any mooring. Docking is
 * offered to the search at the least each trip could take, and sailed only if the search gets that far
 * ({@link QueryTransports#offer}), so the search, not distance, picks where to dock.</li>
 * </ul>
 */
public final class SailingQuery
{
	/** The heuristic's accepted layers for a boarding: reached with or without a bank visit. */
	private static final int ANY_BANK_STATE = 3;
	// A target at sea is sailed to now from the first one reached of the 3 nearest, and from any other once the search
	// reaches it
	private static final int BOARDINGS = 1, BOARDINGS_TRIED = 3;

	/** The heuristic's targets: tiles, the bank states each accepts, and the cost left from each. */
	@Value
	@Accessors(fluent = true)
	public static class HeuristicTargets
	{
		int[] tiles, layers, seedCosts;
	}

	private final CollisionMap map;
	// The account's boats and moorings; NONE if the query doesn't sail
	private final PreparedSailingCapability sailing;
	// The map's sea and stored legs; null if the query doesn't sail
	private final SeaFlags flags;
	private final SailingLegs stored;
	private final int start;
	private final Set<Integer> landTargets;
	// The targets at sea, and those a transport sails to
	private final int[] atSea;
	private final Set<Integer> seaTargets = new HashSet<>();
	private final QueryTransports transports;
	// The least cost of boarding at each land tile and sailing on to a target at sea, for the heuristic
	private final Map<Integer, Integer> boardingBounds = new LinkedHashMap<>();
	// How to draw each of this query's transports, on first ask
	private final Map<Transport, Supplier<int[]>> drawings = new IdentityHashMap<>();
	private long nanos;

	private SailingQuery(CollisionMap map, PreparedSailingCapability sailing, int start, Set<Integer> targets)
	{
		boolean sails = sailing != PreparedSailingCapability.NONE;
		this.map = map;
		this.sailing = sailing;
		this.flags = sails ? SeaFlags.of(map) : null;
		this.stored = sails ? SailingLegs.of(map) : null;
		this.start = start;
		this.landTargets = new HashSet<>(targets);
		this.atSea = sails ? targets.stream().filter(flags::contains).mapToInt(Integer::intValue).toArray() : new int[0];
		this.transports = new QueryTransports(sailing.fleet().aboard() != null);
	}

	/** The sailing for a query from {@code start} to {@code targets} with {@code capability}. */
	public static SailingQuery prepare(CollisionMap map, PreparedSailingCapability capability, int start, Set<Integer> targets)
	{
		long started = System.nanoTime();
		boolean sails = capability.active() && SeaFlags.of(map).present() && SailingLegs.of(map).present();
		SailingQuery query = new SailingQuery(map, sails ? capability : PreparedSailingCapability.NONE, start, targets);
		if (sails)
		{
			for (Map.Entry<SailingVessel, Map<SailingMooring, Integer>> boat
				: SailingTransports.boardings(capability.fleet(), capability.moorings(), query.stored).entrySet())
				query.toTargets(boat.getKey(), boat.getValue());
			SailingFleet.Aboard aboard = capability.fleet().aboard();
			if (aboard != null) query.fromAboard(aboard);
			query.landTargets.removeAll(query.seaTargets);
		}
		query.nanos = System.nanoTime() - started;
		return query;
	}

	/** This query's own transports, for the search. */
	public QueryTransports transports()
	{
		return transports;
	}

	/** The targets walked to: all of them but those reached aboard. */
	public Set<Integer> landTargets()
	{
		return landTargets;
	}

	/** Whether {@code tile} is a target at sea some route sails to. */
	public boolean isSeaTarget(int tile)
	{
		return seaTargets.contains(tile);
	}

	/** Whether some target at sea is sailed to: a route can end there. */
	public boolean sailsToTarget()
	{
		return !seaTargets.isEmpty();
	}

	/**
	 * The heuristic's targets: the land goals {@code tiles} with their {@code layers}, each target at sea, and each
	 * mooring a target at sea is boarded at, seeded with a bound on boarding and sailing from it.
	 */
	public HeuristicTargets heuristicTargets(int[] tiles, int[] layers)
	{
		int total = tiles.length + seaTargets.size() + boardingBounds.size();
		int[] allTiles = Arrays.copyOf(tiles, total), allLayers = Arrays.copyOf(layers, total), seeds = new int[total];
		int i = tiles.length;
		for (int target : seaTargets)
		{
			allTiles[i] = target;
			allLayers[i++] = ANY_BANK_STATE;
		}
		for (Map.Entry<Integer, Integer> boarding : boardingBounds.entrySet())
		{
			allTiles[i] = boarding.getKey();
			allLayers[i] = ANY_BANK_STATE;
			seeds[i++] = boarding.getValue();
		}
		return new HeuristicTargets(allTiles, allLayers, seeds);
	}

	/** Time spent planning at sea and drawing routes' stretches at sea, in nanoseconds. */
	public long nanos()
	{
		return nanos;
	}

	/** A route with its stretches at sea drawn, and where each step of the route it was made from went. */
	public static final class Filled
	{
		public final List<PathStep> path;
		public final int[] indices;

		Filled(List<PathStep> path, int[] indices)
		{
			this.path = path;
			this.indices = indices;
		}
	}

	/**
	 * {@code path} with each stretch at sea drawn as the boat's tile after every move, before the step that docks. A
	 * route that ends at sea ends on the last of them, with the boarding shown at the first.
	 */
	public Filled fill(List<PathStep> path)
	{
		long started = System.nanoTime();
		List<PathStep> out = new ArrayList<>(path.size() + 64);
		int[] indices = new int[path.size()];
		for (int i = 0; i < path.size(); i++)
		{
			PathStep step = path.get(i);
			Transport transport = step.getTransport();
			int[] tiles = transport == null || !transport.getType().isSailing() ? null : draw(transport);
			if (tiles == null)
			{
				indices[i] = out.size();
				out.add(step);
				continue;
			}
			BankVisitState banked = path.get(i - 1).getBankVisitState();
			boolean fromBoat = transport.getOrigin() == start && transports.startsAboard();
			// Leaving the boat the route started aboard: the start is the boat at sea
			if (fromBoat) out.set(out.size() - 1, PathStep.sailing(start, banked));
			boolean ashore = !seaTargets.contains(step.getPackedPosition());
			for (int k = 0; k < tiles.length; k++)
			{
				Transport shown = k == 0 && !ashore && !fromBoat ? transport : null;
				out.add(PathStep.sailing(tiles[k], banked, shown));
			}
			if (ashore)
			{
				indices[i] = out.size();
				out.add(step);
			}
			else
			{
				indices[i] = out.size() - 1;
			}
		}
		nanos += System.nanoTime() - started;
		return new Filled(out, indices);
	}

	private int[] draw(Transport transport)
	{
		SailingLegs.Leg leg = sailing.legs().leg(transport);
		if (leg != null) return SailingLegs.tiles(leg);
		Supplier<int[]> drawing = drawings.get(transport);
		return drawing == null ? null : drawing.get();
	}

	// Each target at sea from the moorings this boat can be boarded at: sailed now from the nearest, which shows whether
	// the boat can get there at all, and offered from each other at the least its trip could take, so a route never
	// sails to a nearer one only to board again there. The search's estimate is hinted at each by that least
	private void toTargets(SailingVessel vessel, Map<SailingMooring, Integer> boardings)
	{
		for (int target : atSea)
		{
			int[] over = over(vessel, target);
			if (over.length == 0) continue;
			Map<SailingMooring, SeaSearch.Path> sailed = nearest(boardings.keySet(), vessel, target, BOARDINGS, BOARDINGS_TRIED,
				mooring -> SeaSearch.sail(map, flags, vessel, flags.castOff(mooring, vessel), over));
			for (SailingMooring mooring : sailed.keySet()) board(vessel, boardings, mooring, target, sailed.get(mooring));
			// None of the nearest reaching it, the boat can't get there: its parts keep it out
			if (!sailed.values().stream().anyMatch(Objects::nonNull)) continue;
			for (SailingMooring mooring : boardings.keySet())
			{
				int[] castOff = flags.castOff(mooring, vessel);
				if (sailed.containsKey(mooring) || !mooring.fits(vessel) || castOff.length == 0) continue;
				int least = SeaSearch.leastTicks(vessel, castOff, over), coins = boardings.get(mooring);
				boardingBounds.merge(mooring.landTile(), SailingMooring.BOARD_TICKS + least, Math::min);
				offer(coins, SailingMooring.BOARD_TICKS, least, most -> SeaSearch.sail(map, flags, vessel, castOff, over, most),
					ticks -> boarding(vessel, mooring, target, ticks, coins));
			}
		}
	}

	// Boarding vessel at mooring and sailing path to target at sea, if there is a path
	private void board(SailingVessel vessel, Map<SailingMooring, Integer> boardings, SailingMooring mooring, int target,
		SeaSearch.Path path)
	{
		if (path == null) return;
		Transport transport = boarding(vessel, mooring, target, path.ticks, boardings.get(mooring));
		add(transport, boardings.get(mooring), path);
		seaTargets.add(target);
		boardingBounds.merge(mooring.landTile(), transport.getDuration(), Math::min);
	}

	// Boarding vessel at mooring, for coins, and sailing ticks to target at sea
	private Transport boarding(SailingVessel vessel, SailingMooring mooring, int target, int ticks, int coins)
	{
		return SailingTransports.withRecovery(new Transport.TransportBuilder().origin(mooring.landTile()).destination(target)
			.type(TransportType.SAILING).duration(SailingMooring.BOARD_TICKS + ticks)
			.displayInfo("Board " + SailingTransports.name(vessel) + " at " + mooring.name()).build(), coins);
	}

	// Off the boat aboard: docked at any mooring, offered at the least the trip could take, or sailed straight to a target
	private void fromAboard(SailingFleet.Aboard aboard)
	{
		SailingVessel vessel = aboard.vessel();
		int[] boat = {start};
		if (!flags.water(vessel, start))
		{
			fromMoored(vessel, start);
			return;
		}
		for (SailingMooring mooring : sailing.moorings())
		{
			int[] castOff = flags.castOff(mooring, vessel);
			if (!mooring.fits(vessel) || castOff.length == 0) continue;
			offer(0, SailingMooring.DISEMBARK_TICKS, SeaSearch.leastTicks(vessel, boat, castOff),
				most -> SeaSearch.sail(map, flags, vessel, boat, castOff, most), ticks -> dock(mooring, ticks));
		}
		toTargetsFrom(vessel, start, boat);
	}

	// Docking at mooring from the boat at the start, after sailing ticks
	private Transport dock(SailingMooring mooring, int ticks)
	{
		return new Transport.TransportBuilder().origin(start).destination(mooring.landTile()).type(TransportType.SAILING)
			.duration(ticks + SailingMooring.DISEMBARK_TICKS).displayInfo("Dock at " + mooring.name()).build();
	}

	// Aboard a boat still at its mooring, as if just boarded there: docking again, or a stored leg on
	private void fromMoored(SailingVessel vessel, int boat)
	{
		SailingMooring here = null;
		for (SailingMooring mooring : sailing.moorings())
		{
			if (!mooring.inDockingRange(boat) || !mooring.fits(vessel) || !stored.hasLegs(vessel, mooring)) continue;
			if (here == null || Tiles.distance(boat, mooring.berthTile()) < Tiles.distance(boat, here.berthTile())) here = mooring;
		}
		if (here == null) return;
		add(dock(here, 0), 0);
		for (SailingMooring to : sailing.moorings())
		{
			if (to == here || !to.fits(vessel)) continue;
			SailingLegs.Leg leg = stored.leg(vessel, here, to);
			if (leg == null) continue;
			Transport transport = new Transport.TransportBuilder().origin(boat).destination(to.landTile())
				.type(TransportType.SAILING).duration(SailingLegs.ticks(leg, vessel) + SailingMooring.DISEMBARK_TICKS)
				.displayInfo("Sail " + SailingTransports.name(vessel) + " to " + to.name()).build();
			add(transport, 0);
			drawings.put(transport, () -> SailingLegs.tiles(leg));
		}
		toTargetsFrom(vessel, boat, flags.castOff(here, vessel));
	}

	// Each target at sea, sailed straight from the boat aboard at boat, from any of from
	private void toTargetsFrom(SailingVessel vessel, int boat, int[] from)
	{
		for (int target : atSea)
		{
			SeaSearch.Path path = SeaSearch.sail(map, flags, vessel, from, over(vessel, target));
			if (path == null) continue;
			add(new Transport.TransportBuilder().origin(boat).destination(target).type(TransportType.SAILING)
				.duration(path.ticks).displayInfo("Sail " + SailingTransports.name(vessel) + " to the target").build(), 0, path);
			seaTargets.add(target);
		}
	}

	// A transport needing coins only in the layer that has them: carried, or after a bank visit
	private void add(Transport transport, int coins)
	{
		if (coins <= sailing.fleet().carriedCoins()) transports.add(BankVisitState.CARRIED, transport);
		transports.add(BankVisitState.BANKED, transport);
	}

	// As add, drawn along path
	private void add(Transport transport, int coins, SeaSearch.Path path)
	{
		add(transport, coins);
		drawings.put(transport, () -> path.tiles);
	}

	// A trip needing coins, offered as add adds, at least ticks at sea plus fixed ticks around it: worked out by
	// sailing (sail, given the most ticks at sea that can matter), made into a transport (transport, given the ticks
	// sailed) and drawn along the way
	private void offer(int coins, int fixed, int least, IntFunction<SeaSearch.Path> sail, IntFunction<Transport> transport)
	{
		IntFunction<Transport> workOut = most ->
		{
			SeaSearch.Path path = sail.apply(most == Integer.MAX_VALUE ? most : most - fixed);
			if (path == null) return null;
			Transport sailed = transport.apply(path.ticks);
			drawings.put(sailed, () -> path.tiles);
			return sailed;
		};
		Transport atLeast = transport.apply(least);
		if (coins <= sailing.fleet().carriedCoins()) transports.offer(BankVisitState.CARRIED, atLeast, workOut);
		transports.offer(BankVisitState.BANKED, atLeast, workOut);
	}

	// The water near target the boat can be on with its hull over it
	private int[] over(SailingVessel vessel, int target)
	{
		return Arrays.stream(Tiles.within(target, vessel.kind().reach())).filter(tile -> flags.water(vessel, tile)).toArray();
	}

	// The ways vessel sails to or from tile (by sail) from the candidates nearest it, until wanted are reached or tries
	// tried. Nearest are those the sailing data lists as quickest from tile's patch of sea; then the rest by their
	// stored leg to the quickest of those, as near it by sea is near tile; then any without a leg there, in a line
	private Map<SailingMooring, SeaSearch.Path> nearest(Collection<SailingMooring> candidates, SailingVessel vessel, int tile,
		int wanted, int tries, Function<SailingMooring, SeaSearch.Path> sail)
	{
		List<Integer> bySea = Arrays.stream(flags.nearby(vessel.kind(), tile)).boxed().collect(Collectors.toList());
		SailingMooring quickest = bySea.isEmpty() ? null : SailingMoorings.all().get(bySea.get(0));
		ToIntFunction<SailingMooring> rank = mooring ->
		{
			if (bySea.contains(mooring.id())) return bySea.indexOf(mooring.id());
			SailingLegs.Leg leg = quickest == null ? null : stored.leg(vessel, mooring, quickest);
			return leg == null ? Integer.MAX_VALUE : bySea.size() + SailingLegs.ticks(leg, vessel);
		};
		List<SailingMooring> usable = candidates.stream().filter(mooring -> mooring.fits(vessel) && flags.castOff(mooring, vessel).length > 0)
			.sorted(Comparator.comparingInt(rank).thenComparingDouble(mooring -> Tiles.distance(tile, mooring.berthTile())))
			.collect(Collectors.toList());
		// Each mooring tried, with its way, or null where the boat can't sail
		Map<SailingMooring, SeaSearch.Path> sailed = new LinkedHashMap<>();
		int tried = 0, reached = 0;
		while (tried < usable.size() && tried < tries && reached < wanted)
		{
			SailingMooring mooring = usable.get(tried++);
			SeaSearch.Path path = sail.apply(mooring);
			sailed.put(mooring, path);
			if (path != null) reached++;
		}
		return sailed;
	}
}
