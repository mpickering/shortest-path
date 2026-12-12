package shortestpath.pathfinder.sailing;

import java.util.*;
import shortestpath.Util;
import shortestpath.WorldPointUtil;
import shortestpath.sailing.SeaArea;
import shortestpath.transport.parser.TransportRecord;
import shortestpath.transport.parser.TsvParser;
import shortestpath.transport.parser.WorldPointParser;

/**
 * Places where the game moves a boat at sea to another place at sea, loaded from {@value #RESOURCE}: the cave mouth
 * into Wyrmscraig Cavern, and the Gwenith Glide's portals round Prifddinas. Each link works both ways. A boat within
 * {@link #REACH} tiles of either end may take it, coming out on the other end facing any way after the link's
 * ticks (the game may turn it, and a narrow cave pool leaves no room to turn), if its kind fits and it can be on the other end ({@link SeaFlags#water}).
 * <p>
 * Ends are numbered {@code 2 * link + side}, so an end's other end is {@code end ^ 1}. A stored leg names the end it
 * comes out at ({@link SailingLegs}).
 */
public final class SeaLinks
{
	public static final String RESOURCE = "/sailing/links.tsv";
	/** How near an end a boat must be to take the link, in tiles each way. */
	public static final int REACH = 2;

	private static final SeaLinks ALL = load();

	private final String[] names;
	private final int[] tiles, ticks;
	private final Set<SailingVessel.Kind>[] kinds;
	// The restricted area each link needs the boat to enter, or null
	private final SeaArea[] needs;

	@SuppressWarnings("unchecked")
	private SeaLinks(List<String> names, List<int[]> ends, List<Integer> ticks, List<Set<SailingVessel.Kind>> kinds,
		List<SeaArea> needs)
	{
		this.needs = needs.toArray(new SeaArea[0]);
		this.names = names.toArray(new String[0]);
		this.tiles = new int[ends.size() * 2];
		for (int link = 0; link < ends.size(); link++)
		{
			tiles[2 * link] = ends.get(link)[0];
			tiles[2 * link + 1] = ends.get(link)[1];
		}
		this.ticks = ticks.stream().mapToInt(Integer::intValue).toArray();
		this.kinds = kinds.toArray(new Set[0]);
	}

	/** The links in the plugin's resource. */
	public static SeaLinks all()
	{
		return ALL;
	}

	/** How many ends there are: twice the links. */
	public int ends()
	{
		return tiles.length;
	}

	/** The tile of end {@code end}. */
	public int tile(int end)
	{
		return tiles[end];
	}

	/** The ticks taking the link of {@code end} takes, either way. */
	public int ticks(int end)
	{
		return ticks[end >> 1];
	}

	/** The name of the link of {@code end}. */
	public String name(int end)
	{
		return names[end >> 1];
	}

	/** Whether a boat of {@code kind} fits through the link of {@code end}. */
	public boolean fits(SailingVessel.Kind kind, int end)
	{
		Set<SailingVessel.Kind> fit = kinds[end >> 1];
		return fit.isEmpty() || fit.contains(kind);
	}

	/** Whether {@code vessel} may take the link of {@code end}: it fits, and its parts let it enter the area it needs. */
	public boolean allows(SailingVessel vessel, int end)
	{
		SeaArea need = needs[end >> 1];
		return fits(vessel.kind(), end) && (need == null || vessel.canEnter(need));
	}

	/** The restricted area the link of {@code end} needs, or {@code null}. */
	public SeaArea needs(int end)
	{
		return needs[end >> 1];
	}

	/** Whether (x, y) is near enough end {@code end} to take its link. */
	public boolean near(int end, int x, int y)
	{
		int tile = tiles[end];
		return Math.abs(WorldPointUtil.unpackWorldX(tile) - x) <= REACH && Math.abs(WorldPointUtil.unpackWorldY(tile) - y) <= REACH;
	}

	/**
	 * The ends {@code vessel} comes out at by a link taken from (x, y): the other end of each end it is near and whose
	 * link it fits through, where it can be. {@code out} must hold {@link #ends()}; returns how many were written.
	 */
	public int from(SeaFlags flags, SailingVessel vessel, int x, int y, int[] out)
	{
		int count = 0;
		for (int end = 0; end < tiles.length; end++)
		{
			if (!near(end, x, y) || !allows(vessel, end)) continue;
			int other = end ^ 1;
			if (flags.water(vessel, tiles[other])) out[count++] = other;
		}
		return count;
	}

	/** The end a link from {@code from} comes out at on {@code to}, or -1 if no link goes so. */
	public int landing(int from, int to)
	{
		int x = WorldPointUtil.unpackWorldX(from), y = WorldPointUtil.unpackWorldY(from);
		for (int end = 0; end < tiles.length; end++)
		{
			if (tiles[end ^ 1] == to && near(end, x, y)) return end ^ 1;
		}
		return -1;
	}

	private static SeaLinks load()
	{
		try
		{
			return parse(Util.resourceString(RESOURCE));
		}
		catch (java.io.IOException error)
		{
			throw new IllegalStateException("cannot read " + RESOURCE, error);
		}
	}

	/** Parses the links TSV. */
	static SeaLinks parse(String contents)
	{
		WorldPointParser points = new WorldPointParser();
		List<String> names = new ArrayList<>();
		List<int[]> ends = new ArrayList<>();
		List<Integer> ticks = new ArrayList<>();
		List<Set<SailingVessel.Kind>> kinds = new ArrayList<>();
		List<SeaArea> needs = new ArrayList<>();
		for (TransportRecord row : new TsvParser().parse(contents))
		{
			Set<SailingVessel.Kind> fit = EnumSet.noneOf(SailingVessel.Kind.class);
			for (String kind : row.get("Vessels").split(","))
			{
				if (!kind.isBlank()) fit.add(SailingVessel.Kind.valueOf(kind.trim()));
			}
			names.add(row.get("Name"));
			ends.add(new int[] {points.parse(row.get("From")), points.parse(row.get("To"))});
			ticks.add(Integer.parseInt(row.get("Ticks")));
			kinds.add(fit);
			String need = row.get("Needs");
			needs.add(need.isBlank() ? null : SeaArea.valueOf(need.trim()));
		}
		if (ends.size() * 2 > 127) throw new IllegalStateException("too many sea links");
		return new SeaLinks(names, ends, ticks, kinds, needs);
	}
}
