package shortestpath.pathfinder;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.Value;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.astar.*;
import shortestpath.requirement.PreferredBanks;

/**
 * How cheaply the player reaches each bank from anywhere: the cheapest teleport they can cast, then
 * the travel to the bank. Each bank is one search from a tile with no walkable land, so its route
 * has to start with a teleport cast from anywhere.
 *
 * <p>The account and restrictions are taken when this is created, on the client thread like a
 * route's. {@link #search} then runs once per bank on the pathfinding thread; the listeners hear
 * once every bank is done.
 */
public final class BankReach
{
	/** Outside the wilderness, with no walkable tile near it. */
	static final int NOWHERE = WorldPointUtil.packWorldPoint(0, 0, 0);
	/** A bank no route reaches can search the whole map; give up on it after this long. */
	private static final long SEARCH_NANOS = 200_000_000L;

	/** A bank's cost and the item or spell its route teleports with first. */
	@Value
	public static class Reach
	{
		int cost;
		String teleport;
	}

	private final Supplier<RoutingStatic> routingStatic;
	private final CollisionMap collision;
	private final PreparedRoutingAccount account;
	private final Map<String, SearchRestrictions> restrictions = new HashMap<>();
	// A session of its own, so the banks' targets don't push the route's out of the shared cache.
	private final AStarRoutingSession session = new AStarRoutingSession();
	// Guarded by this.
	private final Map<String, Reach> reached = new HashMap<>();
	private final Set<String> searched = new HashSet<>();
	private final List<Consumer<Map<String, Reach>>> listeners = new ArrayList<>();
	private volatile boolean cancelled;

	public BankReach(PathfinderConfig config, PreparedRoutingAccount account, Supplier<RoutingStatic> routingStatic)
	{
		this.routingStatic = routingStatic;
		this.collision = config.getMap();
		this.account = account;
		for (String name : PreferredBanks.NAMES)
		{
			restrictions.put(name, AStarPathfinder.restrictions(config, PreferredBanks.tiles(Set.of(name))));
		}
	}

	/** The banks to {@link #search}, each once. */
	public List<String> names()
	{
		return PreferredBanks.NAMES;
	}

	/** The account's fingerprint: the reach is the same while it is. */
	public long fingerprint()
	{
		return account.fingerprint();
	}

	/** Searches stop, and the listeners never hear. */
	public void cancel()
	{
		cancelled = true;
	}

	/** Tells {@code listener} each bank's reach, absent where no route was found, once all are searched. */
	public synchronized void listen(Consumer<Map<String, Reach>> listener)
	{
		if (searched.size() == PreferredBanks.NAMES.size()) listener.accept(Map.copyOf(reached));
		else listeners.add(listener);
	}

	/** Finds the cheapest route to the named bank; on the pathfinding thread. */
	public void search(String name)
	{
		if (cancelled) return;
		Reach reach = route(name);
		List<Consumer<Map<String, Reach>>> done;
		Map<String, Reach> result;
		synchronized (this)
		{
			if (reach != null) reached.put(name, reach);
			searched.add(name);
			if (cancelled || searched.size() != PreferredBanks.NAMES.size()) return;
			done = List.copyOf(listeners);
			listeners.clear();
			result = Map.copyOf(reached);
		}
		done.forEach(listener -> listener.accept(result));
	}

	private Reach route(String name)
	{
		RoutingStatic stat = routingStatic.get();
		// Only the bank tiles routing banks at, as a route to bank would.
		Set<Integer> reachable = new HashSet<>();
		for (int i = 0; i < stat.reachableBankCount(); i++) reachable.add(stat.reachableBankTile(i));
		int[] tiles = PreferredBanks.tiles(Set.of(name)).stream()
			.filter(tile -> reachable.contains(tile) && account.bankAccessible(tile))
			.mapToInt(Integer::intValue).sorted().toArray();
		if (tiles.length == 0) return null;

		SiteGraph graph = session.graph(stat, account).value();
		PreparedTarget target = session.target(graph, collision, tiles).value();
		long deadline = System.nanoTime() + SEARCH_NANOS;
		AStarForwardSearch.Result result = target.search(NOWHERE,
			() -> cancelled || System.nanoTime() > deadline, 1, restrictions.get(name),
			AStarForwardSearch.NO_PROGRESS, (tile, banked) -> Arrays.binarySearch(tiles, tile) >= 0,
			StartOverlay.of(stat, collision, NOWHERE));
		if (!result.reached()) return null;
		// The item or spell alone: "Amulet of glory: Edgeville" under Edgeville says the bank twice.
		String teleport = result.path().stream().filter(step -> step.getTransport() != null).findFirst()
			.map(step -> step.getTransport().getDisplayInfo()).map(info -> info.split(": ", 2)[0]).orElse(null);
		return new Reach(result.cost(), teleport);
	}
}
