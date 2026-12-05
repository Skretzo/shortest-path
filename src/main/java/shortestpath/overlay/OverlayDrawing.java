package shortestpath.overlay;

import java.util.*;
import java.util.function.IntConsumer;

import shortestpath.pathfinder.*;
import shortestpath.presentation.PathAnnotator;

final class OverlayDrawing
{
	private OverlayDrawing()
	{
	}

	/**
	 * The shared {@code " (Exit: …)"} suffix both overlays append to a
	 * transport label when the transport leads into a POH — the tile
	 * overlay's per-transport hint and the world-map tooltip row. Returns
	 * {@code null} when there is no exit info to append, so each caller
	 * keeps its own append target and its own argument order.
	 */
	static String pohExitSuffix(PathAnnotator annotator, int destination, List<PathStep> path,
		int pathIndex)
	{
		String pohExitInfo = annotator.getPohExitInfo(destination, path, pathIndex);
		return pohExitInfo == null ? null : " (Exit: " + pohExitInfo + ")";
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
