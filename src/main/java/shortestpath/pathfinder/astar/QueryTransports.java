package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.IntConsumer;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.transport.Transport;

/**
 * Transports for one route query only, by bank layer and origin tile, taken beside the account's own: sailing to a
 * target at sea, or leaving the boat the route starts aboard. A route that starts aboard ({@link #startsAboard}) leaves
 * its start only by these, and its teleports are cast once it is ashore. Some are only worked out
 * the first time the search reaches their origin ({@link #addLazily}).
 */
public final class QueryTransports
{
	public static final QueryTransports NONE = new QueryTransports(false);
	private static final Transport[] EMPTY = new Transport[0];

	private final boolean startsAboard;
	@SuppressWarnings("unchecked")
	private final PrimitiveIntHashMap<List<Transport>>[] byLayer = new PrimitiveIntHashMap[] {
		new PrimitiveIntHashMap<>(8), new PrimitiveIntHashMap<>(8)};
	// What adds each origin's transports the first time the search reaches it; DONE once it has
	private final PrimitiveIntHashMap<IntConsumer> lazy = new PrimitiveIntHashMap<>(8);
	private static final IntConsumer DONE = budget ->
	{
	};

	public QueryTransports(boolean startsAboard)
	{
		this.startsAboard = startsAboard;
	}

	/** Adds {@code transport}, costing its duration, in bank layer {@code banked}. */
	public QueryTransports add(BankVisitState banked, Transport transport)
	{
		PrimitiveIntHashMap<List<Transport>> layer = byLayer[layer(banked)];
		List<Transport> here = layer.get(transport.getOrigin());
		if (here == null)
		{
			here = new ArrayList<>();
			layer.put(transport.getOrigin(), here);
		}
		here.add(transport);
		return this;
	}

	/**
	 * Has {@code addFrom} add the transports from {@code origin}, the first time the search reaches it. It is given the
	 * most a transport from there may cost and still lead to a cheaper route than one already found, or
	 * {@link Integer#MAX_VALUE} before one has been; it need not add any that cost more.
	 */
	public QueryTransports addLazily(int origin, IntConsumer addFrom)
	{
		IntConsumer before = lazy.get(origin);
		lazy.put(origin, before == null ? addFrom : budget ->
		{
			before.accept(budget);
			addFrom.accept(budget);
		});
		return this;
	}

	public boolean startsAboard()
	{
		return startsAboard;
	}

	/** The transports from {@code origin}; {@code budget} is what {@link #addLazily} gives its adder. */
	Transport[] at(int origin, BankVisitState banked, int budget)
	{
		IntConsumer pending = lazy.get(origin);
		if (pending != null && pending != DONE)
		{
			lazy.put(origin, DONE);
			pending.accept(budget);
		}
		List<Transport> here = byLayer[layer(banked)].get(origin);
		return here == null ? EMPTY : here.toArray(EMPTY);
	}

	private static int layer(BankVisitState banked)
	{
		return banked == BankVisitState.BANKED ? 1 : 0;
	}
}
