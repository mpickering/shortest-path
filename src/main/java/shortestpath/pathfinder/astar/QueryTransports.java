package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.transport.Transport;

/**
 * Transports for one route query only, by bank layer and origin tile, taken beside the account's own: sailing to a
 * target at sea, or leaving the boat the route starts aboard. A route that starts aboard ({@link #startsAboard}) leaves
 * its start only by these, and its teleports are cast once it is ashore. Some are only worked out
 * the first time the search reaches their origin ({@link #addLazily}); some are offered at the least they could cost,
 * and only worked out if the search reaches that cost ({@link #offer}).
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
	private final PrimitiveIntHashMap<List<Offer>> offers = new PrimitiveIntHashMap<>(8);
	private static final Offer[] NO_OFFERS = new Offer[0];

	/**
	 * A transport whose cost is only known once it is worked out: {@link #least} has its origin and destination, and
	 * costs the least it could. {@link #workOut} is given the most it may cost to matter, and gives the transport, or
	 * null if there is none within that.
	 */
	public static final class Offer
	{
		final Transport least;
		final IntFunction<Transport> workOut;

		Offer(Transport least, IntFunction<Transport> workOut)
		{
			this.least = least;
			this.workOut = workOut;
		}
	}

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

	/**
	 * Offers a transport in either bank layer at {@code least}'s cost, the least it could cost: the search works it out
	 * ({@code workOut}) only once no route it has yet could beat that, so the transports it never needs are never worked
	 * out, and none cheaper is missed.
	 */
	public QueryTransports offer(Transport least, IntFunction<Transport> workOut)
	{
		List<Offer> here = offers.get(least.getOrigin());
		if (here == null)
		{
			here = new ArrayList<>();
			offers.put(least.getOrigin(), here);
		}
		here.add(new Offer(least, workOut));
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

	/** The transports offered from {@code origin}. */
	Offer[] offersAt(int origin)
	{
		List<Offer> here = offers.get(origin);
		return here == null ? NO_OFFERS : here.toArray(NO_OFFERS);
	}

	private static int layer(BankVisitState banked)
	{
		return banked == BankVisitState.BANKED ? 1 : 0;
	}
}
