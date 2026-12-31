package shortestpath.overlay;

import java.util.*;
import java.util.function.IntConsumer;

import net.runelite.api.Client;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.*;
import shortestpath.presentation.RoutePlan;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;

final class OverlayDrawing
{
	private OverlayDrawing()
	{
	}

	/** How far along the plan's route the player is, or -1. */
	static int progress(Client client, Settings settings, RoutePlan plan)
	{
		if (client.getLocalPlayer() == null)
		{
			return -1;
		}
		int playerLocation = WorldPointUtil.fromLocalInstance(client, client.getLocalPlayer().getLocalLocation());
		return RoutePlan.progress(plan.path, playerLocation, settings.num(ConfigKey.RECALCULATE_DISTANCE));
	}

	/** Whether the path ends at step {@code index} or changes direction there. */
	static boolean isTurn(List<PathStep> path, int index)
	{
		if (index == path.size() - 1)
		{
			return true;
		}
		int previous = path.get(index - 1).getPackedPosition();
		int current = path.get(index).getPackedPosition();
		int next = path.get(index + 1).getPackedPosition();
		return WorldPointUtil.unpackWorldX(current) * 2 != WorldPointUtil.unpackWorldX(previous) + WorldPointUtil.unpackWorldX(next)
			|| WorldPointUtil.unpackWorldY(current) * 2 != WorldPointUtil.unpackWorldY(previous) + WorldPointUtil.unpackWorldY(next);
	}

	/**
	 * The shared unreached-target pass every path overlay runs after its route
	 * drawing: yield each requested target the returned path does not already end
	 * on, so the caller can mark it (calculating colour, tooltip, tile). The
	 * {@code !path.isEmpty()} guard is part of the contract — no markers render
	 * before a route exists.
	 */
	static void forEachUnreachedTarget(ActiveSearch search, List<PathStep> path, IntConsumer draw)
	{
		for (int target : search.getTargets().points())
		{
			if (!path.isEmpty() && target != path.get(path.size() - 1).getPackedPosition())
			{
				draw.accept(target);
			}
		}
	}
}
