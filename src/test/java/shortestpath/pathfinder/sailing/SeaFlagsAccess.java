package shortestpath.pathfinder.sailing;

/** QA only: the sea flags' package checks, for tests outside the package. */
public final class SeaFlagsAccess
{
	private SeaFlagsAccess()
	{
	}

	public static boolean water(SeaFlags flags, SailingVessel vessel, int tile)
	{
		return flags.water(vessel, tile);
	}
}
