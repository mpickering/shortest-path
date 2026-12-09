package shortestpath.pathfinder.sailing;

import java.util.*;
import java.util.function.Function;
import lombok.Value;
import lombok.experimental.Accessors;
import shortestpath.pathfinder.*;
import shortestpath.pathfinder.astar.*;
import shortestpath.transport.*;

/**
 * What sailing adds to one route query. Between moorings a boat sails its stored legs, which are the account's own
 * transports ({@link SailingTransports}). The rest are trips planned here: to a target at sea from each mooring a boat
 * can be boarded at, and from the boat a route starts aboard, to a target at sea or docking at any mooring. A trip is
 * planned only where the sea's bodies of water show the boat can get there ({@link SeaFlags#connects}). Each is offered
 * to the route search at the least it could take, in a line in open water, and sailed by one {@link SeaSearch} only if
 * the search gets that far ({@link QueryTransports#offer}), so the search, not distance, picks where to board and dock.
 * The way sailed is both what a trip costs and what {@link #fill} draws.
 */
public final class SailingQuery
{
	/** The heuristic's accepted layers for a boarding: reached with or without a bank visit. */
	private static final int ANY_BANK_STATE = 3;
	// A trip is sailed only within twice the ticks of a straight line, plus this many: one that must go farther round is
	// left to another
	private static final int DETOUR_TICKS = 60;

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
	private long nanos;

	private SailingQuery(CollisionMap map, PreparedSailingCapability sailing, int start, Set<Integer> targets)
	{
		boolean sails = sailing != PreparedSailingCapability.NONE;
		this.map = map;
		this.sailing = sailing;
		this.flags = sails ? SeaFlags.of(map) : null;
		this.stored = sails ? flags.legs() : null;
		this.start = start;
		this.landTargets = new HashSet<>(targets);
		this.atSea = sails ? targets.stream().filter(flags::contains).mapToInt(Integer::intValue).toArray() : new int[0];
		this.transports = new QueryTransports(sailing.fleet().aboard() != null);
	}

	/** The sailing for a query from {@code start} to {@code targets} with {@code capability}. */
	public static SailingQuery prepare(CollisionMap map, PreparedSailingCapability capability, int start, Set<Integer> targets)
	{
		long started = System.nanoTime();
		boolean sails = capability.active() && SeaFlags.of(map).present() && SeaFlags.of(map).legs().present();
		SailingQuery query = new SailingQuery(map, sails ? capability : PreparedSailingCapability.NONE, start, targets);
		if (sails)
		{
			capability.transports().boardings().forEach(query::toTargets);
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
	 * The heuristic's targets: the land goals {@code tiles} with their {@code layers}, each target at sea, and where each
	 * trip to one starts, seeded with the least the trip could take.
	 */
	public HeuristicTargets heuristicTargets(int[] tiles, int[] layers)
	{
		Map<Integer, Integer> boardingBounds = transports.leastOnto(seaTargets::contains);
		// The boat a route starts aboard is left by its own trips and never walked to
		if (transports.startsAboard()) boardingBounds.remove(start);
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
	@lombok.AllArgsConstructor
	public static final class Filled
	{
		public final List<PathStep> path;
		public final int[] indices;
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
			Transport.Sailing sailed = transport == null ? null : transport.getSailing();
			int[] tiles = sailed == null || sailed.getTiles() == null ? null : sailed.getTiles().get();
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

	// Each target at sea the boat can get to, from each mooring it can be boarded at
	private void toTargets(SailingVessel vessel, Map<SailingMooring, Integer> boardings)
	{
		for (int target : atSea)
		{
			int[] over = over(vessel, target);
			boardings.forEach((mooring, coins) ->
			{
				int[] castOff = flags.castOff(mooring, vessel);
				if (!mooring.fits(vessel) || !flags.connects(vessel, castOff, over)) return;
				trip(vessel, castOff, over, SailingMooring.BOARD_TICKS, path -> SailingTransports.transport(mooring.landTile(),
					target, SailingMooring.BOARD_TICKS + path.ticks, "Board " + SailingTransports.name(vessel) + " at "
						+ mooring.name(), vessel, () -> path.tiles, coins));
				seaTargets.add(target);
			});
		}
	}

	// Off the boat aboard: docking at any mooring, or sailing straight to a target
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
			if (!mooring.fits(vessel) || !flags.connects(vessel, boat, castOff)) continue;
			trip(vessel, boat, castOff, SailingMooring.DISEMBARK_TICKS, path -> dock(vessel, mooring, path));
		}
		toTargetsFrom(vessel, start, boat);
	}

	// Docking vessel at mooring from the start, after sailing path there, or straight away with none
	private Transport dock(SailingVessel vessel, SailingMooring mooring, SeaSearch.Path path)
	{
		return SailingTransports.transport(start, mooring.landTile(),
			(path == null ? 0 : path.ticks) + SailingMooring.DISEMBARK_TICKS, "Dock at " + mooring.name(), vessel,
			path == null ? null : () -> path.tiles, 0);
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
		add(dock(vessel, here, null));
		SailingTransports.legs(vessel, here, sailing.moorings(), stored, boat, 0, 0).forEach(this::add);
		toTargetsFrom(vessel, boat, flags.castOff(here, vessel));
	}

	// Each target at sea the boat aboard at boat can get to, sailed straight from any of from
	private void toTargetsFrom(SailingVessel vessel, int boat, int[] from)
	{
		for (int target : atSea)
		{
			int[] over = over(vessel, target);
			if (!flags.connects(vessel, from, over)) continue;
			trip(vessel, from, over, 0, path -> SailingTransports.transport(boat, target, path.ticks,
				"Sail " + SailingTransports.name(vessel) + " to the target", vessel, () -> path.tiles, 0));
			seaTargets.add(target);
		}
	}

	// A transport known now, in each bank layer that has its items, such as a shipwright's fee
	private void add(Transport transport)
	{
		transports.add(layers(transport), transport);
	}

	// A trip vessel sails from any of from to any of to, between fixed ticks around it, made into a transport (make):
	// offered at the least it could take, and sailed within the most ticks that can matter, and the detour allowed, if
	// the search gets that far
	private void trip(SailingVessel vessel, int[] from, int[] to, int fixed, Function<SeaSearch.Path, Transport> make)
	{
		int least = SeaSearch.leastTicks(vessel, from, to);
		Transport atLeast = make.apply(new SeaSearch.Path(new int[0], least));
		transports.offer(layers(atLeast), atLeast, most ->
		{
			int atSea = Math.min(2 * least + DETOUR_TICKS, most == Integer.MAX_VALUE ? most : most - fixed);
			SeaSearch.Path path = SeaSearch.sail(map, flags, vessel, from, to, atSea);
			return path == null ? null : make.apply(path);
		});
	}

	// The bank layers that have transport's items
	private List<BankVisitState> layers(Transport transport)
	{
		List<BankVisitState> layers = new ArrayList<>();
		for (BankVisitState banked : BankVisitState.values())
			if (sailing.usable().test(transport, banked)) layers.add(banked);
		return layers;
	}

	// The water near target the boat can be on with its hull over it
	private int[] over(SailingVessel vessel, int target)
	{
		return Arrays.stream(Tiles.within(target, vessel.kind().reach())).filter(tile -> flags.water(vessel, tile)).toArray();
	}
}
