package shortestpath.pathfinder.astar;

import java.util.*;
import java.util.function.IntFunction;
import shortestpath.PrimitiveIntHashMap;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.transport.Transport;

/**
 * Transports for one route query only, by bank layer and origin tile, taken beside the account's own: sailing to a
 * target at sea, or leaving the boat the route starts aboard. A route that starts aboard ({@link #startsAboard}) leaves
 * its start only by these. Some are known now ({@link #add}); others are offered at the least they could cost, and
 * only worked out if the search gets that far ({@link #offer}).
 */
public final class QueryTransports
{
	public static final QueryTransports NONE = new QueryTransports(false);
	private static final Transport[] EMPTY = new Transport[0];
	private static final Offer[] NO_OFFERS = new Offer[0];

	private final boolean startsAboard;
	@SuppressWarnings("unchecked")
	private final PrimitiveIntHashMap<List<Transport>>[] byLayer = new PrimitiveIntHashMap[] {
		new PrimitiveIntHashMap<>(8), new PrimitiveIntHashMap<>(8)};
	@SuppressWarnings("unchecked")
	private final PrimitiveIntHashMap<List<Offer>>[] offers = new PrimitiveIntHashMap[] {
		new PrimitiveIntHashMap<>(8), new PrimitiveIntHashMap<>(8)};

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
		at(byLayer, banked, transport.getOrigin()).add(transport);
		return this;
	}

	/**
	 * Offers a transport in bank layer {@code banked} at {@code least}'s cost, the least it could cost: the search works
	 * it out ({@code workOut}) only once no route it has yet could beat that, so the transports it never needs are never
	 * worked out, and none cheaper is missed.
	 */
	public QueryTransports offer(BankVisitState banked, Transport least, IntFunction<Transport> workOut)
	{
		at(offers, banked, least.getOrigin()).add(new Offer(least, workOut));
		return this;
	}

	public boolean startsAboard()
	{
		return startsAboard;
	}

	/** The transports from {@code origin}. */
	Transport[] at(int origin, BankVisitState banked)
	{
		List<Transport> here = byLayer[layer(banked)].get(origin);
		return here == null ? EMPTY : here.toArray(EMPTY);
	}

	/** The transports offered from {@code origin}. */
	Offer[] offersAt(int origin, BankVisitState banked)
	{
		List<Offer> here = offers[layer(banked)].get(origin);
		return here == null ? NO_OFFERS : here.toArray(NO_OFFERS);
	}

	private static <T> List<T> at(PrimitiveIntHashMap<List<T>>[] byLayer, BankVisitState banked, int origin)
	{
		PrimitiveIntHashMap<List<T>> layer = byLayer[layer(banked)];
		List<T> here = layer.get(origin);
		if (here == null)
		{
			here = new ArrayList<>();
			layer.put(origin, here);
		}
		return here;
	}

	private static int layer(BankVisitState banked)
	{
		return banked == BankVisitState.BANKED ? 1 : 0;
	}
}
