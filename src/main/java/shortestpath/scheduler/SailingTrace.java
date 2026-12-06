package shortestpath.scheduler;

import java.util.*;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.gameval.VarbitID;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;

/**
 * A temporary trace of sailing, to the client log (lines start "[sailing-trace]"), to compare how a player really
 * sails with the route drawn: each tick aboard, the boat's position within its tile, its heading and speed settings;
 * each new route's sea points; boarding and leaving; and each restart with its reason.
 */
@Slf4j
@Singleton
public class SailingTrace
{
	private final Client client;
	private final PathScheduler scheduler;
	private final DebugState debugState;

	private boolean wasAboard;
	private List<PathStep> lastPath;
	private DebugState.Restart lastRestart;

	@Inject
	public SailingTrace(Client client, PathScheduler scheduler, DebugState debugState)
	{
		this.client = client;
		this.scheduler = scheduler;
		this.debugState = debugState;
	}

	/** Client thread, once a game tick. */
	public void onGameTick()
	{
		Player player = client.getLocalPlayer();
		if (player == null) return;
		int tick = client.getTickCount();
		WorldEntity boat = WorldPointUtil.boat(client, player);
		boolean aboard = boat != null;
		if (aboard != wasAboard)
		{
			log.info("[sailing-trace] tick={} {} at {}", tick, aboard ? "boarded" : "left boat",
				point(WorldPointUtil.fromLocalInstance(client, player)));
			wasAboard = aboard;
		}

		DebugState.Restart restart = debugState.getRestart();
		if (restart != null && restart != lastRestart)
		{
			log.info("[sailing-trace] tick={} restart #{} reason='{}' requested={} outcome={}", tick, restart.count,
				restart.reason, restart.tick, restart.outcome);
			lastRestart = restart;
		}

		ActiveSearch search = scheduler.getActiveSearch();
		List<PathStep> path = search == null || !search.isDone() ? null : search.getPath();
		if (path != null && path != lastPath && hasSailing(path))
		{
			log.info("[sailing-trace] tick={} route start={} steps={} sea={}", tick, point(search.getStart()), path.size(),
				seaSteps(path));
		}
		if (path != null) lastPath = path;

		if (!aboard) return;
		LocalPoint at = boat.getLocalLocation();
		LocalPoint target = boat.getTargetLocation();
		log.info("[sailing-trace] tick={} boat={} sub=({},{}) target={} orient={} targetOrient={} moveMode={} baseSpeed={}"
				+ " boost={}",
			tick, at == null ? "?" : point(WorldPointUtil.fromLocalInstance(client, at)),
			at == null ? 0 : at.getX() & 127, at == null ? 0 : at.getY() & 127,
			target == null ? "?" : point(WorldPointUtil.fromLocalInstance(client, target)) + "+("
				+ (target.getX() & 127) + "," + (target.getY() & 127) + ")",
			boat.getOrientation(), boat.getTargetOrientation(),
			client.getVarbitValue(VarbitID.SAILING_SIDEPANEL_BOAT_MOVE_MODE),
			client.getVarbitValue(VarbitID.SAILING_SIDEPANEL_BOAT_BASESPEED),
			client.getVarbitValue(VarbitID.SAILING_SIDEPANEL_BOAT_SPEEDBOOST_DURATION));
	}

	private static boolean hasSailing(List<PathStep> path)
	{
		for (PathStep step : path) if (step.isSailing()) return true;
		return false;
	}

	// The sea points, with the land steps either side of each stretch
	private static String seaSteps(List<PathStep> path)
	{
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < path.size(); i++)
		{
			boolean near = path.get(i).isSailing() || i > 0 && path.get(i - 1).isSailing()
				|| i + 1 < path.size() && path.get(i + 1).isSailing();
			if (!near) continue;
			if (out.length() > 0) out.append(' ');
			out.append(i).append(path.get(i).isSailing() ? ":" : ":land:").append(point(path.get(i).getPackedPosition()));
		}
		return out.toString();
	}

	private static String point(int packed)
	{
		if (packed == WorldPointUtil.UNDEFINED) return "?";
		return WorldPointUtil.unpackWorldX(packed) + "," + WorldPointUtil.unpackWorldY(packed) + ","
			+ WorldPointUtil.unpackWorldPlane(packed);
	}
}
