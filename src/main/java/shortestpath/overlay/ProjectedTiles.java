package shortestpath.overlay;

import java.util.function.*;

import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.coords.LocalPoint;

import shortestpath.*;

/**
 * The shared packed-point projection walk: map a packed world point through
 * {@link WorldPointUtil#toLocalInstance} (one point, or several inside an
 * instance), convert each mapped point to a {@link LocalPoint}, apply the
 * caller's projector, and hand each non-null projection to the consumer.
 * Iterating every mapped point — not just the first — is the contract the
 * tile fills rely on inside instances.
 * <p>
 * The baked-in skips are: the {@link WorldPointUtil#UNDEFINED} sentinel, a
 * null local point, and a null projection. The sentinel check is a
 * normalization, not a uniform former guard — only {@code drawTile} and
 * {@code tileCenter} tested for it, while {@code drawOnMinimap},
 * {@code drawLabelAtPackedLocation}, and {@code drawTeleportPulse} relied on
 * {@code toLocalPoint(UNDEFINED)} returning {@code null}; hoisting it here is
 * safe because a sentinel can never project. Per-site input guards
 * ({@code client == null}, {@code b == UNDEFINED}) and pre-projection checks
 * like {@code tileCenter}'s plane test stay at the call sites — the optional
 * {@code pointFilter} is the slot that check folds into later. The consumer
 * returning {@code true} stops the walk early ({@code tileCenter}'s
 * first-valid semantics).
 * <p>
 * This package is a leaf: nothing here may reference the plugin type.
 */
final class ProjectedTiles
{
	private ProjectedTiles()
	{
	}

	static <T> void eachProjectedTile(Client client, int packed, IntPredicate pointFilter,
		Function<LocalPoint, T> projector, Predicate<T> consumer)
	{
		PrimitiveIntList points = WorldPointUtil.toLocalInstance(client, packed);
		for (int i = 0; i < points.size(); i++)
		{
			int point = points.get(i);
			if (point == WorldPointUtil.UNDEFINED || (pointFilter != null && !pointFilter.test(point)))
			{
				continue;
			}

			LocalPoint lp = WorldPointUtil.toLocalPoint(client, point);
			if (lp == null)
			{
				continue;
			}

			T result = projector.apply(lp);
			if (result == null)
			{
				continue;
			}

			if (consumer.test(result))
			{
				return;
			}
		}
	}

	static Point tileCenter(Client client, int b)
	{
		if (b == WorldPointUtil.UNDEFINED)
		{
			return null;
		}

		// Map the canonical point into the viewed instance before checking the
		// plane — inside an instance (e.g. a POH) the stored template plane can
		// differ from the instance plane without being on a different floor.
		// The point filter runs pre-projection so an out-of-plane mapped point
		// never reaches toLocalPoint, and the consumer's early exit keeps the
		// first-valid selection.
		final Point[] centre = new Point[1];
		ProjectedTiles.eachProjectedTile(client, b,
			point -> WorldPointUtil.unpackWorldPlane(point) == client.getTopLevelWorldView().getPlane(),
			lp -> Perspective.getCanvasTilePoly(client, lp), poly ->
			{
				int cx = poly.getBounds().x + poly.getBounds().width / 2;
				int cy = poly.getBounds().y + poly.getBounds().height / 2;
				centre[0] = new Point(cx, cy);
				return true;
			});
		return centre[0];
	}
}
