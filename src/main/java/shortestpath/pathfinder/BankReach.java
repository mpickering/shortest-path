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
 * the travel to the bank. One search from a tile with no walkable land, so every route starts with
 * a teleport cast from anywhere, settles every bank within {@link #LIMIT}.
 *
 * <p>The account and restrictions are taken when this is created, on the client thread like a
 * route's. {@link #search} then runs on the pathfinding thread, and the listeners hear when it ends.
 */
public final class BankReach
{
	/** Outside the wilderness, with no walkable tile near it. */
	static final int NOWHERE = WorldPointUtil.packWorldPoint(0, 0, 0);
	/** Banks further than this are only reported as beyond it, so the search stays small. */
	public static final int LIMIT = 20;

	/** A bank's cost and the item or spell its route teleports with first. */
	@Value
	public static class Reach
	{
		int cost;
		String teleport;
	}

	/** A bank whose cheapest route costs more than {@link #LIMIT}. */
	public static final Reach BEYOND = new Reach(Integer.MAX_VALUE, null);

	private final Supplier<RoutingStatic> routingStatic;
	private final CollisionMap collision;
	private final PreparedRoutingAccount account;
	// No bank is in the wilderness, so no bank lifts avoiding it.
	private final SearchRestrictions restrictions;
	// Guarded by this; null until the search ends.
	private Map<String, Reach> reach;
	private final List<Consumer<Map<String, Reach>>> listeners = new ArrayList<>();
	private volatile boolean cancelled;

	public BankReach(PathfinderConfig config, PreparedRoutingAccount account, Supplier<RoutingStatic> routingStatic)
	{
		this.routingStatic = routingStatic;
		this.collision = config.getMap();
		this.account = account;
		this.restrictions = AStarPathfinder.restrictions(config, Set.of());
	}

	/** The account's fingerprint: the reach is the same while it is. */
	public long fingerprint()
	{
		return account.fingerprint();
	}

	/** The search stops, and the listeners never hear. */
	public void cancel()
	{
		cancelled = true;
	}

	/**
	 * Tells {@code listener} each bank's reach once the search ends: {@link #BEYOND} past the
	 * {@link #LIMIT}, and absent for banks the player can't use or no route ever reaches.
	 */
	public synchronized void listen(Consumer<Map<String, Reach>> listener)
	{
		if (reach != null) listener.accept(reach);
		else listeners.add(listener);
	}

	/** Searches every bank at once; on the pathfinding thread. */
	public void search()
	{
		if (cancelled) return;
		RoutingStatic stat = routingStatic.get();
		// Only the bank tiles routing banks at, as a route to bank would.
		Map<Integer, String> names = new HashMap<>();
		for (int i = 0; i < stat.reachableBankCount(); i++)
		{
			int tile = stat.reachableBankTile(i);
			String name = PreferredBanks.name(tile);
			if (name != null && account.bankAccessible(tile)) names.put(tile, name);
		}
		Map<String, Reach> found = new HashMap<>();
		names.values().forEach(name -> found.put(name, BEYOND));
		if (!names.isEmpty()) settle(stat, names, found);
		List<Consumer<Map<String, Reach>>> waiting;
		synchronized (this)
		{
			if (cancelled) return;
			reach = Map.copyOf(found);
			waiting = List.copyOf(listeners);
			listeners.clear();
		}
		waiting.forEach(listener -> listener.accept(reach));
	}

	/** Settles the named bank tiles within the limit into {@code found}. */
	private void settle(RoutingStatic stat, Map<Integer, String> names, Map<String, Reach> found)
	{
		Set<String> settled = new HashSet<>();
		// Guided towards the nearest bank, so teleports landing far from every bank are never walked from.
		PreparedTarget targets = PreparedTarget.prepare(new SiteGraph(stat, account), collision,
			names.keySet().stream().mapToInt(Integer::intValue).toArray());
		AStarForwardSearch.settleTargets(targets.overlay(), targets.heuristic(), NOWHERE, () -> cancelled, restrictions,
			StartOverlay.of(stat, collision, NOWHERE), LIMIT, (route, tile) ->
			{
				String name = names.get(tile);
				if (settled.add(name)) found.put(name, new Reach(route.cost(route.size() - 1), teleport(route)));
			});
	}

	/** The item or spell alone: "Amulet of glory: Edgeville" under Edgeville says the bank twice. */
	private static String teleport(AStarRoute route)
	{
		return route.steps().stream().filter(step -> step.getTransport() != null).findFirst()
			.map(step -> step.getTransport().getDisplayInfo()).map(info -> info.split(": ", 2)[0]).orElse(null);
	}
}
