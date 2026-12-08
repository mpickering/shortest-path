package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.Value;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.astar.*;
import shortestpath.transport.*;

/**
 * What sailing adds to one route query beyond the account's transports between moorings ({@link SailingTransports}):
 * transports to each target at sea from the nearest moorings a boat can leave from, and, for a route that starts
 * aboard, off the boat to the nearest moorings or straight to a target. Each is one {@link SeaSearch} by the boat's
 * own moves with its hull checked, aimed straight at where it goes, so the way it finds is both what it costs and what
 * {@link #fill} draws. A stored leg is drawn as it was sailed.
 */
public final class SailingQuery
{
	/** The heuristic's accepted layers for a boarding: reached with or without a bank visit. */
	private static final int ANY_BANK_STATE = 3;
	// A boat at sea docks at the first 4 moorings reached of the 8 nearest it. A target at sea is sailed to now from the
	// first one reached of the 3 nearest, and from any other once the search reaches it
	private static final int DOCKINGS = 4, DOCKINGS_TRIED = 8, BOARDINGS = 1, BOARDINGS_TRIED = 3;

	/** The heuristic's targets: tiles, the bank states each accepts, and the cost left from each. */
	@Value
	@Accessors(fluent = true)
	public static class HeuristicTargets
	{
		int[] tiles, layers, seedCosts;
	}

	private final int start;
	private final Set<Integer> landTargets;
	private final Set<Integer> seaTargets = new HashSet<>();
	private final QueryTransports transports;
	// The least cost of boarding at each land tile and sailing on to a target at sea, for the heuristic
	private final Map<Integer, Integer> boardingBounds = new LinkedHashMap<>();
	private final SailingTransports legs;
	// How to draw each of this query's transports, on first ask
	private final Map<Transport, Supplier<int[]>> drawings = new IdentityHashMap<>();
	private long nanos;

	private SailingQuery(int start, Set<Integer> targets, boolean startsAboard, SailingTransports legs)
	{
		this.start = start;
		this.landTargets = new HashSet<>(targets);
		this.transports = new QueryTransports(startsAboard);
		this.legs = legs;
	}

	/** The sailing for a query from {@code start} to {@code targets} with {@code capability}. */
	public static SailingQuery prepare(CollisionMap map, PreparedSailingCapability capability, int start, Set<Integer> targets)
	{
		long started = System.nanoTime();
		if (!capability.active()) return new SailingQuery(start, targets, false, SailingTransports.NONE);
		SeaFlags flags = SeaFlags.of(map);
		SailingLegs stored = SailingLegs.of(map);
		SailingFleet fleet = capability.fleet();
		boolean sails = flags.present() && stored.present();
		SailingFleet.Aboard aboard = sails ? fleet.aboard() : null;
		SailingQuery query = new SailingQuery(start, targets, aboard != null, sails ? capability.legs() : SailingTransports.NONE);
		if (!sails) return query;
		int[] seaTargets = targets.stream().filter(flags::contains).mapToInt(Integer::intValue).toArray();
		Planner planner = query.new Planner(map, flags, stored, fleet, capability.moorings(), seaTargets);
		for (Map.Entry<SailingVessel, Map<SailingMooring, Integer>> boat
			: SailingTransports.boardings(fleet, capability.moorings(), stored).entrySet())
			planner.toTargets(boat.getKey(), boat.getValue());
		if (aboard != null) planner.fromAboard(aboard);
		query.landTargets.removeAll(query.seaTargets);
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

	/** Whether the query adds anything to the search. */
	public boolean sails()
	{
		return !seaTargets.isEmpty() || transports.startsAboard();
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

	/** Time spent planning at sea, in nanoseconds. */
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
		return new Filled(out, indices);
	}

	private int[] draw(Transport transport)
	{
		SailingLegs.Leg leg = legs.leg(transport);
		if (leg != null) return SailingLegs.tiles(leg);
		Supplier<int[]> drawing = drawings.get(transport);
		return drawing == null ? null : drawing.get();
	}

	/** Plans one query's transports at sea. */
	private final class Planner
	{
		private final CollisionMap map;
		private final SeaFlags flags;
		private final SailingLegs stored;
		private final SailingFleet fleet;
		private final Collection<SailingMooring> moorings;
		private final int[] targets;

		Planner(CollisionMap map, SeaFlags flags, SailingLegs stored, SailingFleet fleet, Collection<SailingMooring> moorings,
			int[] targets)
		{
			this.map = map;
			this.flags = flags;
			this.stored = stored;
			this.fleet = fleet;
			this.moorings = moorings;
			this.targets = targets;
		}

		// Each target at sea from the moorings this boat can be boarded at: sailed now from the nearest, and from each
		// other once the search reaches it, so a route never sails to a nearer one only to board again there. The
		// search's estimate is hinted at each of those by the least its trip could take
		void toTargets(SailingVessel vessel, Map<SailingMooring, Integer> boardings)
		{
			for (int target : targets)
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
					int least = SeaSearch.leastTicks(vessel, castOff, over);
					boardingBounds.merge(mooring.landTile(), SailingMooring.BOARD_TICKS + least, Math::min);
					transports.addLazily(mooring.landTile(), budget ->
					{
						// Only a trip quicker than the budget allows can make a cheaper route
						int most = budget == Integer.MAX_VALUE ? budget : budget - SailingMooring.BOARD_TICKS;
						if (most >= least) board(vessel, boardings, mooring, target, SeaSearch.sail(map, flags, vessel, castOff, over, most));
					});
				}
			}
		}

		// Boarding vessel at mooring and sailing path to target at sea, if there is a path
		private void board(SailingVessel vessel, Map<SailingMooring, Integer> boardings, SailingMooring mooring, int target,
			SeaSearch.Path path)
		{
			if (path == null) return;
			Transport transport = SailingTransports.withRecovery(new Transport.TransportBuilder()
				.origin(mooring.landTile()).destination(target).type(TransportType.SAILING)
				.duration(SailingMooring.BOARD_TICKS + path.ticks)
				.displayInfo("Board " + SailingTransports.name(vessel) + " at " + mooring.name()).build(),
				boardings.get(mooring));
			add(transport, boardings.get(mooring), path);
			seaTargets.add(target);
			boardingBounds.merge(mooring.landTile(), transport.getDuration(), Math::min);
		}

		// Off the boat aboard: docked at the nearest moorings, or sailed straight to a target
		void fromAboard(SailingFleet.Aboard aboard)
		{
			SailingVessel vessel = aboard.vessel();
			int boat = start;
			if (!flags.water(vessel, boat))
			{
				fromMoored(vessel, boat);
				return;
			}
			Map<SailingMooring, SeaSearch.Path> sailed = nearest(moorings, vessel, boat, DOCKINGS, DOCKINGS_TRIED,
				mooring -> SeaSearch.sail(map, flags, vessel, new int[] {boat}, flags.castOff(mooring, vessel)));
			for (SailingMooring mooring : sailed.keySet())
			{
				SeaSearch.Path path = sailed.get(mooring);
				if (path == null) continue;
				add(new Transport.TransportBuilder().origin(boat).destination(mooring.landTile()).type(TransportType.SAILING)
					.duration(path.ticks + SailingMooring.DISEMBARK_TICKS).displayInfo("Dock at " + mooring.name()).build(), 0, path);
			}
			toTargetsFrom(vessel, boat, new int[] {boat});
		}

		// Aboard a boat still at its mooring, as if just boarded there: docking again, or a stored leg on
		private void fromMoored(SailingVessel vessel, int boat)
		{
			SailingMooring here = null;
			for (SailingMooring mooring : moorings)
			{
				if (!mooring.inDockingRange(boat) || !mooring.fits(vessel) || !stored.hasLegs(vessel, mooring)) continue;
				if (here == null || Tiles.distance(boat, mooring.berthTile()) < Tiles.distance(boat, here.berthTile())) here = mooring;
			}
			if (here == null) return;
			add(new Transport.TransportBuilder().origin(boat).destination(here.landTile()).type(TransportType.SAILING)
				.duration(SailingMooring.DISEMBARK_TICKS).displayInfo("Dock at " + here.name()).build(), 0);
			for (SailingMooring to : moorings)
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
			for (int target : targets)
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
			if (coins <= fleet.carriedCoins()) transports.add(BankVisitState.CARRIED, transport);
			transports.add(BankVisitState.BANKED, transport);
		}

		// As add, drawn along path
		private void add(Transport transport, int coins, SeaSearch.Path path)
		{
			add(transport, coins);
			drawings.put(transport, () -> path.tiles);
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
}
