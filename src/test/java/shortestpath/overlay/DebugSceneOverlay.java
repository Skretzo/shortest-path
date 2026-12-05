package shortestpath.overlay;

import com.google.inject.Inject;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.Tile;
import net.runelite.client.ui.overlay.*;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.presentation.PathAnnotator;
import shortestpath.settings.ConfigKey;
import shortestpath.settings.Settings;
import shortestpath.transport.Transport;

public class DebugSceneOverlay extends Overlay
{
	private final Client client;
	private final PathAnnotator annotator;
	private final Settings settings;

	@Inject
	public DebugSceneOverlay(Client client, PathAnnotator annotator, Settings settings)
	{
		this.client = client;
		this.annotator = annotator;
		this.settings = settings;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW - 0.01f);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (settings.bool(ConfigKey.DRAW_TRANSPORTS))
		{
			renderTransports(graphics);
		}
		if (settings.bool(ConfigKey.DRAW_COLLISION_MAP))
		{
			renderCollisionMap(graphics);
		}
		return null;
	}

	private static final Color COLOR_AVAILABLE = Color.WHITE;
	private static final Color COLOR_UNAVAILABLE = Color.ORANGE;

	private void renderTransports(Graphics2D graphics)
	{
		DebugTransports.forEachDisplayTransport(annotator, new DebugTransports.TransportVisitor()
		{
			private Point ca;
			private boolean drawStart;
			private StringBuilder s;

			@Override
			public boolean beginOrigin(int origin)
			{
				ca = ProjectedTiles.tileCenter(client, origin);
				if (ca == null)
				{
					return false;
				}
				drawStart = false;
				s = new StringBuilder();
				return true;
			}

			@Override
			public void visit(int origin, Transport b, boolean isAvailable)
			{
				graphics.setColor(isAvailable ? COLOR_AVAILABLE : COLOR_UNAVAILABLE);

				int destination = b.getDestination();
				if (destination == Transport.UNDEFINED_DESTINATION)
				{
					return;
				}
				Point cb = ProjectedTiles.tileCenter(client, destination);
				if (cb != null)
				{
					graphics.drawLine(ca.getX(), ca.getY(), cb.getX(), cb.getY());
					drawStart = true;
				}
				if (WorldPointUtil.unpackWorldPlane(destination) > WorldPointUtil.unpackWorldPlane(origin))
				{
					s.append("+");
				}
				else if (WorldPointUtil.unpackWorldPlane(destination) < WorldPointUtil.unpackWorldPlane(origin))
				{
					s.append("-");
				}
				else
				{
					s.append("=");
				}
			}

			@Override
			public void endOrigin(int origin)
			{
				if (drawStart)
				{
					fillTile(client, graphics, origin, settings.get(ConfigKey.COLOUR_TRANSPORTS));
				}

				graphics.setColor(Color.WHITE);
				graphics.drawString(s.toString(), ca.getX(), ca.getY());
			}
		});
	}

	private void renderCollisionMap(Graphics2D graphics)
	{
		CollisionMap map = annotator.getMap();
		for (Tile[] row : client.getTopLevelWorldView().getScene().getTiles()[client.getTopLevelWorldView().getPlane()])
		{
			for (Tile tile : row)
			{
				if (tile == null)
				{
					continue;
				}

				Polygon tilePolygon = Perspective.getCanvasTilePoly(client, tile.getLocalLocation());

				if (tilePolygon == null)
				{
					continue;
				}

				int location = WorldPointUtil.fromLocalInstance(client, tile.getLocalLocation());
				int x = WorldPointUtil.unpackWorldX(location);
				int y = WorldPointUtil.unpackWorldY(location);
				int z = WorldPointUtil.unpackWorldPlane(location);

				String s = (!map.n(x, y, z) ? "n" : "") +
					(!map.s(x, y, z) ? "s" : "") +
					(!map.e(x, y, z) ? "e" : "") +
					(!map.w(x, y, z) ? "w" : "");

				if (map.isBlocked(x, y, z))
				{
					graphics.setColor(settings.get(ConfigKey.COLOUR_COLLISION_MAP));
					graphics.fill(tilePolygon);
				}
				if (!s.isEmpty() && !s.equals("nsew"))
				{
					graphics.setColor(Color.WHITE);
					int stringX = (int) (tilePolygon.getBounds().getCenterX()
						- graphics.getFontMetrics().getStringBounds(s, graphics).getWidth() / 2);
					int stringY = (int) tilePolygon.getBounds().getCenterY();
					graphics.drawString(s, stringX, stringY);
				}
			}
		}
	}

	static void fillTile(Client client, Graphics2D graphics, int location, Color colour)
	{
		ProjectedTiles.eachProjectedTile(client, location, null,
			lp -> Perspective.getCanvasTilePoly(client, lp), poly ->
			{
				graphics.setColor(colour);
				graphics.fill(poly);
				return false;
			});
	}
}
